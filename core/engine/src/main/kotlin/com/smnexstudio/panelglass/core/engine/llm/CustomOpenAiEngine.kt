package com.smnexstudio.panelglass.core.engine.llm

import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.secure.SecureKeyStore
import com.smnexstudio.panelglass.core.engine.KeyBlocks
import com.smnexstudio.panelglass.core.engine.PromptParts
import com.smnexstudio.panelglass.core.engine.http.HttpEngineSupport
import com.smnexstudio.panelglass.core.model.ModelChoice
import com.smnexstudio.panelglass.core.model.PairSeparator
import com.smnexstudio.panelglass.core.model.TranslationContract
import com.smnexstudio.panelglass.core.model.TranslationGuard
import com.smnexstudio.panelglass.core.model.RoutePrefix
import com.smnexstudio.panelglass.core.model.CustomEndpoint
import com.smnexstudio.panelglass.core.model.CustomProvider
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.CustomAuth
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.PAGE_REQUEST_CAP
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.TranslatedItem
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's own OpenAI-compatible server (the "Custom AI" engine).
 *
 * The base address and the model id come from Settings, the key from the key store. The request is the plain Chat
 * Completions shape with text only: the on-device OCR does the reading, so no image, crop or SFX montage is ever
 * attached. The address is used exactly as the user wrote it — no version segment is appended — and the completions
 * path is added by this engine, so both `https://host/v1` and a pasted `https://host/v1/chat/completions` work.
 *
 * Some compatible servers refuse the optional `temperature` field with a 400. The request is then sent once more
 * without it; that is the only request shape this engine changes.
 */
/** The Anthropic API version this app sends, as its documentation requires on every call. */
private const val ANTHROPIC_VERSION = "2023-06-01"

/**
 * The one string a PLaMo request may not carry anywhere in a message or a `chat_template_kwargs` value: the server
 * answers 400 for it. A term or a line that happens to hold it is left out rather than failing the whole page.
 */
private const val PLAMO_RESERVED = "<|plamo:"

@Singleton
class CustomOpenAiEngine @Inject constructor(
    support: HttpEngineSupport,
    keys: SecureKeyStore,
    private val settings: SettingsRepository,
    /** Which of his keys may not be tried: one for the process, shared with the walk that reads it. */
    private val keyBlocks: KeyBlocks = KeyBlocks(),
) : LlmEngine(support, keys) {
    override val id = EngineId.CUSTOM
    /** Text only: the crops and the SFX montage stay on the phone. */
    override val acceptsImages: Boolean get() = false

    /**
     * The one walk over his keys, kept for the life of the process.
     *
     * It is one object and not one per call because it remembers, in memory, which key answered last in the reader: a new
     * ring on every call would forget that between two pages and ask the dead key first again. Nothing it holds is
     * stored, so a restart begins at the key he selected.
     */
    private val ring = CustomKeyRing(settings, keys, keyBlocks)

    /** The address of the last call, so the connection warm-up reaches the same host. */
    @Volatile private var lastBase: String = ""
    override val warmUrl: String get() = lastBase.trimEnd('/') + "/"

    /**
     * Lets a test point the engine at a plain HTTP MockWebServer. Production never sets it: the address must be
     * HTTPS, and the switch is off unless a test turns it on.
     */
    var allowHttpForTests: Boolean = false

    /**
     * The model one attempt is sent with, when the provider refused the stored id on a route that taught us its
     * addressing segment. It lives in the coroutine context, so one fallback attempt cannot leak into another call.
     */
    private class ModelOverride(val id: String) : kotlin.coroutines.AbstractCoroutineContextElement(ModelOverride) {
        companion object Key : kotlin.coroutines.CoroutineContext.Key<ModelOverride>
    }

    /** The model a call uses: the entry's own, unless this attempt is the one fallback after a refusal. */
    private suspend fun modelOf(entry: CustomAiEntry?): String =
        kotlin.coroutines.coroutineContext[ModelOverride]?.id ?: entry?.model ?: settings.current().modelFor(id)

    /** The normalized base address from Settings, or null when the user has not set a usable one. */
    private fun baseUrl(s: Settings): String? = CustomEndpoint.normalize(s.customBaseUrl, allowHttpForTests)

    /**
     * Translates with the entry the app is set to use, and - when auto-switch is on - with the next one in his order
     * when that key is the reason the call failed.
     *
     * The same [req] is attempted again, so a key that dies mid-run costs the page's next key and not the page. A
     * failure that is not about the key (a busy provider, the connection, our own request, a retired model) stops here
     * rather than walking his keys: see [maySwitchKey]. When every key has been tried, the failure names each of them.
     */
    override suspend fun translate(req: TranslateRequest): List<TranslatedItem> {
        if (req.items.isEmpty()) return emptyList()
        // One page's ceiling, shared by every shape the ladder tries for it, the fallback after a refused id included:
        // a page that keeps being refused is failed rather than re-asked for ever.
        val budget = PageBudget()
        // The id he stored, or the one the provider listed, is always what is asked first. Only a provider that has
        // refused that exact string is answered with the base form once, and only where that cannot mean another model.
        return try {
            translateLadder(req, budget)
        } catch (e: EngineException) {
            val fallback = baseModelAfterRefusal(e, req.customEntryId) ?: throw e
            kotlinx.coroutines.withContext(ModelOverride(fallback)) { translateLadder(req, budget) }
        }
    }

    /**
     * The base form of the stored id, when the provider has just refused that exact id on a route that taught us its
     * addressing segment - or null, and then the refusal stands as it came.
     *
     * One request, once: the stored id is not rewritten, and the answer is not remembered. The bare id is not used when
     * the route lists it as a model of its own: there the two forms are two models, and swapping one for the other
     * would be a change he never asked for, made on a failing path.
     */
    private suspend fun baseModelAfterRefusal(e: EngineException, entryId: String?): String? {
        val refused = e.failure as? EngineFailure.Unavailable ?: return null
        if (!refused.reason.startsWith("HTTP 400")) return null
        val s = settings.current()
        // The entry the page is on, not the one the reader is on: a refused id on a batch page belongs to the batch's
        // entry, and asking the reader's would apply another model's route prefix to this page.
        val entry = entryNamed(entryId) ?: return null
        val prefix = s.customRoutePrefixes[entry.baseUrl] ?: return null
        if (entry.model.length <= prefix.length || !entry.model.startsWith(prefix)) return null
        val base = entry.model.removePrefix(prefix)
        // A model the route lists under that bare name is a different model, not the same one addressed differently.
        if (s.customModels[entry.id].orEmpty().any { it == base || it == prefix + base }) return null
        return base
    }

    /**
     * The entry a call belongs to: the one the page names, while his order still holds it, else the selection.
     *
     * A Studio batch names the entry it is on, and every shape below takes its key, its address and its model from here -
     * the JSON contract, the pair contract, the numbered and plain turns, and PLaMo. Without it a batch that moved off a
     * model went on asking the one it left, in every shape but the JSON one.
     */
    private suspend fun entryNamed(id: String?): CustomAiEntry? {
        val s = settings.current()
        return id?.let { want -> s.customKeys.firstOrNull { it.id == want } } ?: s.customKeyInUse()
    }

    private suspend fun translateLadder(req: TranslateRequest, budget: PageBudget): List<TranslatedItem> {
        // The shape the model is asked in. The family table answers for a model it knows; a model it does not know starts
        // on the JSON contract.
        val entryNow = entryNamed(req.customEntryId)
        val first = if (entryNow?.contract == null) {
            TranslationContract.startingFor(entryNow?.model.orEmpty())
        } else {
            TranslationContract.named(entryNow.contract)
        }
        // A shape he picked in the sheet is the shape the page is asked in, and nothing else is tried: the picker is on
        // that entry's screen, so stepping past his own answer would be the app deciding over him. A locked shape is the
        // same promise made with the switch, and it holds for the reply as well: a page the shape could not carry is
        // reported as the shape's failure, naming the lock, rather than answered in another shape he did not choose.
        val locked = entryNow?.contractLocked == true
        if (entryNow?.contractManual == true || locked) {
            return try {
                translateIn(req, first, budget)
            } catch (refused: GuardRefusal) {
                throw EngineException(EngineFailure.Unavailable(id, if (locked) REASON_SHAPE_LOCKED else refused.reason))
            } catch (e: EngineException) {
                if (locked && e.failure is EngineFailure.Malformed) {
                    throw EngineException(EngineFailure.Unavailable(id, REASON_SHAPE_LOCKED))
                }
                throw e
            }
        }
        var contract = first
        var asked = 0
        var reason = REASON_NO_SHAPE_WORKED
        while (true) {
            asked++
            // The table's first guess is judged on the page itself. Every shape after it is probed first with a few words
            // of the app's own, so a shape that cannot hold a translation costs one small call instead of a page.
            val probed = if (asked == 1) null else probe(contract, req.tgt, budget)
            if (probed == null) {
                try {
                    val out = translateIn(req, contract, budget)
                    if (contract != first) {
                        entryNow?.id?.let { settings.setCustomContract(it, contract.name, manual = false) }
                    }
                    return out
                } catch (refused: GuardRefusal) {
                    reason = refused.reason
                } catch (e: EngineException) {
                    // A reply that was not the shape at all is a shape problem and the next one is worth asking. Every
                    // other failure - a refused key, a busy server, a timeout, the quota - is thrown as it is: another
                    // shape would spend his key on a guess at a page that is not the problem.
                    if (e.failure is EngineFailure.Malformed) reason = REASON_SHAPE_NOT_KEPT else throw e
                }
            } else {
                reason = probed
            }
            contract = TranslationContract.nextAfter(contract) ?: break
        }
        throw EngineException(EngineFailure.Unavailable(id, reason))
    }

    /**
     * A few words of the app's own, asked in [contract] and judged the way a page is.
     *
     * A shape that cannot translate four words cannot translate the page either, and finding that out costs one small
     * call instead of a page. The text names itself, so an answer that somehow reaches a log is never mistaken for the
     * page's own. What comes back is the reason the shape is refused, or null when it holds; a failure that is not about
     * the shape is thrown, never answered by another one.
     */
    private suspend fun probe(contract: TranslationContract, tgt: Lang, budget: PageBudget): String? {
        val request = TranslateRequest(listOf(RegionItem(0, PROBE_IMAGE, RegionKind.ENCLOSED, PROBE_TEXT)), Lang.EN, tgt)
        return try {
            val out = translateIn(request, contract, budget)
            val answer = out.firstOrNull()?.text.orEmpty()
            if (TranslationGuard.refusal(answer, PROBE_TEXT, tgt) == null) null else REASON_NOT_A_TRANSLATION
        } catch (refused: GuardRefusal) {
            refused.reason
        } catch (e: EngineException) {
            if (e.failure is EngineFailure.Malformed) REASON_SHAPE_NOT_KEPT else throw e
        }
    }

    /** One attempt in a given shape: the JSON contract through the key ring, the others by their own calls. */
    private suspend fun translateIn(req: TranslateRequest, contract: TranslationContract, budget: PageBudget): List<TranslatedItem> {
        if (contract != TranslationContract.NORMAL) return translateByContract(req, contract, budget)
        return ring.withKey(id, req.customEntryId) { entry, key ->
            // The ceiling counts every request this page makes, the repair call inside the attempt included.
            translateOnce(
                req,
                Credential(key, entry.baseUrl, modelOf(entry), entry.allowThinking, entry.id, entry.thinkingMode, entry.contract, entry.auth),
                onRequest = { budget.spend() },
            ).let { items -> judge(req, items) }
        }
    }

    /**
     * The guard, over a whole answer: every item is checked against its source, and an item that did not translate is
     * dropped - left as the page drew it - rather than failing the page it arrived with.
     *
     * One bubble the model echoed, read in the wrong script or answered with nothing is not evidence that the shape is
     * wrong, and the pipeline's own contract for a refused item is to leave it alone. Only an answer where nothing at
     * all survived is a refusal of the shape, and that is what moves the ladder to the next one - and not even that when
     * every line asked for was one word with no spaces ([onlySingleWords]).
     */
    /**
     * The guard's own refusal: the model answered, and what it answered was not a translation in the shape asked for.
     *
     * [reason] is the token the failure is reported with, so the screen can say what happened instead of "unavailable";
     * the exception's message is the detail, which is what a log gets.
     */
    private class GuardRefusal(val reason: String, detail: String) : Exception(detail)

    /**
     * One page's requests, counted across every shape the ladder tries for it.
     *
     * The ceiling is his number and it is fixed: a page that has spent it is failed as that page's failure, so the row
     * says so and the batch carries on to the next page instead of spending more on this one.
     */
    private inner class PageBudget(private val limit: Int = MAX_REQUESTS_PER_PAGE) {
        private var made = 0
        fun spend() {
            if (++made > limit) throw EngineException(EngineFailure.Unavailable(id, PAGE_REQUEST_CAP))
        }
    }

    /**
     * Whether every line the request asked for is one word with no spaces: a page of shouts and sound effects.
     *
     * A refusal is evidence of a broken shape only when a real line was asked for. A page of single words has nothing a
     * refusal can be about - a model may simply have no word for a shout - and the pipeline's contract for a refused
     * item is to leave it as the page drew it. So such a page is answered with an empty result rather than a refusal: no
     * shape behind it is asked, no page fails, and every bubble of it stays as drawn while the run carries on.
     */
    private fun onlySingleWords(req: TranslateRequest): Boolean =
        req.items.isNotEmpty() && req.items.all { TranslationGuard.singleToken(it.text) }

    private fun judge(req: TranslateRequest, items: List<TranslatedItem>): List<TranslatedItem> {
        val sources = req.items.associate { it.i to it.text }
        var why: String? = null
        val kept = items.filter { item ->
            val source = sources[item.i]
            if (source == null) return@filter true
            val refusal = TranslationGuard.refusal(item.text, source, req.tgt)
            if (refusal != null && why == null) why = "$refusal (${source.take(40)}...)"
            refusal == null
        }
        // Nothing survived: the answer is not a translation in this shape, which is the ladder's business - unless the
        // page was nothing but single words, which is left as drawn instead.
        if (kept.isEmpty() && items.isNotEmpty() && !onlySingleWords(req)) {
            throw GuardRefusal(REASON_NOT_A_TRANSLATION, why.orEmpty())
        }
        return kept
    }

    /**
     * The three shapes a model that cannot hold a JSON schema is asked in.
     *
     * One text per call for the two that translate a line at a time, and a numbered list for the one that translates
     * but cannot hold a schema: the reply must carry the same number of lines, matched in order. Every answer is judged
     * by [TranslationGuard] before it is used, so a model that answers without translating is refused with what came
     * back rather than drawn on the page.
     */
    private suspend fun translateByContract(req: TranslateRequest, contract: TranslationContract, budget: PageBudget): List<TranslatedItem> {
        val out = ArrayList<TranslatedItem>(req.items.size)
        when (contract) {
            TranslationContract.NMT_PAIR -> {
                // The engine's own format: the language pair and nothing else, with the page's lines joined by a marker
                // the model leaves alone, so a page is one request. The markers are the measured ones, per model, and a
                // marker a line of the page already carries is skipped rather than stripped: the text is sent exactly
                // as it was read.
                val system = "${req.src.code}-${req.tgt.code}"
                val entryNow = entryNamed(req.customEntryId)
                val model = modelOf(entryNow)
                // A marker found on an older ladder is not used: the ladder changed, and it would otherwise win over the
                // new default for ever. A marker found on this ladder is used as it is, with nothing probed again.
                val stored = PairSeparator.decode(entryNow?.pairSeparator)
                val confirmed = entryNow?.thinkingEvidence == CustomAiEntry.THINKING_CONFIRMED
                // A remembered marker is tried first, and on an ordinary page it is the only one tried: that is what
                // keeps a page to one call. A page whose own text carries it cannot be split by it, so the rest of the
                // route's own measured candidates are still offered before the page is asked line by line - and the
                // remembered marker is left as it is, because one unusual page is not evidence about the next one.
                val eligible = PairSeparator.candidatesFor(model, confirmed)
                val ladder = if (stored == null) eligible else listOf(stored) + eligible.filter { it != stored }
                val lines = req.items.map { it.text }
                var split: List<String>? = null
                // A count that does not match moves to the next candidate; a call that failed is that failure and is not
                // answered by spending the rest of the candidates on it. Once a marker is remembered it is the only one
                // tried, so an ordinary page costs one call.
                for (separator in ladder) {
                    // A line that already carries this marker would make the split ambiguous: the candidate is skipped
                    // for this page, not the text changed.
                    if (PairSeparator.collides(lines, separator)) continue
                    val reply = plainCall(system, lines.joinToString(separator), numberedBudget(req), budget, req.customEntryId)
                    val parts = PairSeparator.unnumber(reply.split(separator).map { it.trim() })
                    if (parts.size != req.items.size) continue
                    split = parts
                    if (stored == null) entryNow?.id?.let { settings.setCustomPairSeparator(it, PairSeparator.encode(separator)) }
                    break
                }
                val segments = split
                if (segments != null) {
                    for ((index, item) in req.items.withIndex()) {
                        // A line that did not translate is left as the page drew it, not thrown at the whole page.
                        if (TranslationGuard.refusal(segments[index], item.text, req.tgt) != null) continue
                        out += TranslatedItem(item.i, segments[index])
                    }
                } else {
                    // No marker survived on this page: it is asked line by line, which costs one request per line, and
                    // nothing is remembered from a single page.
                    for (item in req.items) {
                        val line = plainCall(system, item.text, ONE_LINE_TOKENS, budget, req.customEntryId)
                        if (TranslationGuard.refusal(line, item.text, req.tgt) != null) continue
                        out += TranslatedItem(item.i, line.trim())
                    }
                }
                // Every line refused: that is the shape, and the ladder is what answers it.
                // A page of single words is not evidence of a broken shape: it is left as drawn rather than failed.
                if (out.isEmpty() && !onlySingleWords(req)) throw GuardRefusal(REASON_NOT_A_TRANSLATION, "every line of the page was refused")
            }
            TranslationContract.PLAIN_INSTRUCTION -> {
                val base = "Translate to ${req.tgt.displayName}. Reply with the translation only."
                for (item in req.items) {
                    // One line per call, so the glossary is the terms of this line: a term the line never says would be
                    // paid for on every line of the page. The continuity lines and the notes ride in the system line,
                    // which leaves the user turn exactly the line being translated.
                    val reply = plainCall(proseSystem(base, req, listOf(item.text)), item.text, ONE_LINE_TOKENS, budget, req.customEntryId)
                    if (TranslationGuard.refusal(reply, item.text, req.tgt) != null) continue
                    out += TranslatedItem(item.i, reply.trim())
                }
                // A page of single words is not evidence of a broken shape: it is left as drawn rather than failed.
                if (out.isEmpty() && !onlySingleWords(req)) throw GuardRefusal(REASON_NOT_A_TRANSLATION, "every line of the page was refused")
            }
            TranslationContract.NUMBERED_LINES -> {
                val base = "Translate each numbered line to ${req.tgt.displayName}. " +
                    "Reply with the same number of lines, same order, no numbers and no prose."
                // The blocks go in the system line and never in the user turn: that turn is what the reply is counted
                // against, line for line.
                val system = proseSystem(base, req, req.items.map { it.text })
                val numbered = req.items.mapIndexed { index, item -> "${index + 1}. ${item.text}" }.joinToString("\n")
                val reply = plainCall(system, numbered, numberedBudget(req), budget, req.customEntryId)
                val lines = reply.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.size != req.items.size) {
                    // A shape problem, not a server problem: the next shape is worth asking, and the screen says the
                    // count did not match rather than that the engine was unavailable.
                    throw GuardRefusal(REASON_LINE_COUNT, "the model answered ${lines.size} line(s) for ${req.items.size}")
                }
                for ((index, item) in req.items.withIndex()) {
                    val line = lines[index].removePrefix("${index + 1}.").trim()
                    if (TranslationGuard.refusal(line, item.text, req.tgt) != null) continue
                    out += TranslatedItem(item.i, line)
                }
                // A page of single words is not evidence of a broken shape: it is left as drawn rather than failed.
                if (out.isEmpty() && !onlySingleWords(req)) throw GuardRefusal(REASON_NOT_A_TRANSLATION, "every line of the page was refused")
            }
            TranslationContract.PLAMO_TRANSLATE -> {
                // PreferredAI's PLaMo Translate: one user turn holding the page's lines, and the pair in the request's own
                // chat template kwargs. No system message, no tools, no separator of our own - the newline is the one the
                // model was measured to keep, twenty lines out for twenty in.
                //
                // The page's continuity lines and the terms it uses travel the way this model takes them: `context` and
                // `glossary` in the same kwargs, both optional and both left out when empty. A system message is the one
                // thing it refuses outright, so the reader's notes have no place here.
                val lines = req.items.map { it.text }
                val reply = plamoCall(
                    lines, req.src, req.tgt, budget, req.customEntryId,
                    context = PromptParts.context(req.priorContext, req.contextLines).trim(),
                    glossary = PromptParts.glossaryTerms(req.glossary, lines),
                )
                // A trailing blank line is the model's own formatting, not an extra line of the page; a line missing in
                // the middle is the count, and the page fails as it does in the numbered shape.
                val answered = reply.lines().map { it.trim() }.dropLastWhile { it.isEmpty() }
                if (answered.size != req.items.size) {
                    throw GuardRefusal(REASON_LINE_COUNT, "the model answered ${answered.size} line(s) for ${req.items.size}")
                }
                for ((index, item) in req.items.withIndex()) {
                    if (TranslationGuard.refusal(answered[index], item.text, req.tgt) != null) continue
                    out += TranslatedItem(item.i, answered[index])
                }
                // A page of single words is not evidence of a broken shape: it is left as drawn rather than failed.
                if (out.isEmpty() && !onlySingleWords(req)) throw GuardRefusal(REASON_NOT_A_TRANSLATION, "every line of the page was refused")
            }
            TranslationContract.NORMAL -> Unit
        }
        return out
    }

    /**
     * One PLaMo Translate call: the page's lines in a single user turn, separated by newlines, the language pair in
     * `chat_template_kwargs`, and the page's context and terms in the same kwargs when it has any.
     *
     * No system message, no tools and no reply ceiling: the server's own default is a token and a half of answer
     * per token of input plus 256, which is the headroom a page needs - a ceiling of our own arithmetic would cut the
     * last line off a page that translates a little long, and a cut line is a count that does not match.
     *
     * These models are translation engines behind a chat endpoint: they refuse any system message outright ("Provide
     * source/translation pairs followed by one user message") and refuse a request without `target_lang`, so the pair
     * travels in the template's own fields and the codes are the plain ones - `ar`, not `ar-EG`. The lines are sent
     * exactly as they were read.
     */
    private suspend fun plamoCall(
        lines: List<String>,
        src: Lang,
        tgt: Lang,
        budget: PageBudget,
        entryId: String? = null,
        context: String = "",
        glossary: List<Pair<String, String>> = emptyList(),
    ): String {
        budget.spend()
        val entry = entryNamed(entryId)
        val base = CustomEndpoint.normalize(entry?.baseUrl ?: settings.current().customBaseUrl, allowHttpForTests)
            ?: throw EngineException(EngineFailure.Unavailable(id, "No server address configured"))
        val key = keys.getCustom(entry?.id.orEmpty()) ?: throw EngineException(EngineFailure.Unavailable(id, "No key"))
        val reply = support.post(
            id, base.trimEnd('/') + "/chat/completions",
            authHeader(entry?.auth ?: CustomAuth.BEARER, key) + ("Content-Type" to "application/json"),
            plamoBody(modelOf(entry), lines, src, tgt, context, glossary),
        )
        return contentOf(reply) ?: throw EngineException(EngineFailure.Malformed(id))
    }

    /**
     * One plain turn through his own server, with the entry's own key, model and header: the automatic glossary's call.
     *
     * The caller decides whether the entry can answer it at all: a PLaMo Translate entry is a translation engine behind a
     * chat endpoint and refuses any system message, so that route is not asked this way.
     */
    override suspend fun askText(system: String, user: String, maxOutputTokens: Int): String =
        // No request here, and no entry to name: the glossary's own call goes through the selection the app keeps.
        ring.withKey(id) { entry, key ->
            complete(
                Credential(key, entry.baseUrl, modelOf(entry), entry.allowThinking, entry.id, entry.thinkingMode, entry.contract, entry.auth),
                system,
                listOf(Turn("user", user)),
                maxOutputTokens,
            )
        }

    /**
     * The request a PLaMo Translate model takes: one user turn, the pair in the template's own kwargs, and the page's
     * context and terms there too when there are any.
     *
     * `context` is the reference text the whole request is read against (the lines before this page); `glossary` is a
     * list of `{"source", "target"}` and each entry may carry those two keys only. Both are optional and both are
     * absent when empty - an empty string or an empty array is a value the model reads, not a missing one. An entry
     * with a blank side, and any value holding the template's reserved token, would make the server refuse the whole
     * page with a 400, so those are left out here instead.
     */
    internal fun plamoBody(
        model: String,
        lines: List<String>,
        src: Lang,
        tgt: Lang,
        context: String = "",
        glossary: List<Pair<String, String>> = emptyList(),
    ): JsonObject {
        val usableContext = context.trim().takeIf { it.isNotEmpty() && !it.contains(PLAMO_RESERVED) }
        val usableTerms = glossary
            .filter { (source, target) ->
                source.isNotBlank() && target.isNotBlank() &&
                    !source.contains(PLAMO_RESERVED) && !target.contains(PLAMO_RESERVED)
            }
            .take(PromptParts.MAX_TERMS)
        return buildJsonObject {
            put("model", s(model))
            put("messages", buildJsonArray {
                add(obj("role" to s("user"), "content" to s(lines.joinToString("\n"))))
            })
            put("chat_template_kwargs", buildJsonObject {
                put("target_lang", s(TranslationContract.plamoCode(tgt)))
                put("source_lang", s(TranslationContract.plamoCode(src)))
                if (usableContext != null) put("context", s(usableContext))
                if (usableTerms.isNotEmpty()) {
                    put("glossary", buildJsonArray {
                        for ((source, target) in usableTerms) add(buildJsonObject {
                            put("source", s(source))
                            put("target", s(target))
                        })
                    })
                }
            })
        }
    }

    /**
     * A prose shape's system line: its own instruction, then the page's blocks when there are any.
     *
     * [texts] is what the glossary is filtered against - the whole page for a shape that answers once, the one line for
     * a shape that answers line by line.
     */
    private fun proseSystem(base: String, req: TranslateRequest, texts: List<String>): String {
        val blocks = PromptParts.blocks(req.priorContext, req.glossary, texts, req.notes, req.contextLines)
        return if (blocks.isBlank()) base else base + "\n" + blocks
    }

    /**
     * The reply budget for a page of numbered lines: the room the answer needs, not the room the JSON contract's ceiling
     * allows. A page's translation is about as long as its source, so the source's own size is the measure, with room
     * for a model that writes a little more than it was given.
     *
     * Measured on the live endpoint for the pair contract, a twelve-line page: 124 prompt tokens in, 112 completion
     * tokens out, twelve lines back in order. This budget gives that page 252 - a little over twice the answer - which
     * is the headroom a page needs when a translation runs longer than its source.
     *
     * The ceiling is the same one the JSON contract asks a provider for, not the 1024 it used to be: a page of about
     * 3600 characters already needed more than 1024 tokens of answer, so a longer page was cut off mid-reply, the count
     * of lines came back short, and the whole page was refused as [REASON_LINE_COUNT] and asked again in the next shape -
     * paying twice for a page that was translating fine. A ceiling is room a reply may use, not a cost.
     */
    private fun numberedBudget(req: TranslateRequest): Int =
        ((req.items.sumOf { it.text.length } + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN + 128).coerceIn(128, MAX_PAGE_TOKENS)

    /** One plain request: a system line and one user turn, the reply read as text. */
    /**
     * The key header this server takes, as learned or as he picked: `Authorization: Bearer` until a server answers
     * otherwise, `x-api-key` for the gateways that refused Bearer and took this instead, and `api-key` for the Azure
     * OpenAI ones. Never two of them in one request: a server that wants one is entitled to refuse a request carrying
     * another.
     */
    private fun authHeader(auth: CustomAuth, key: String): Map<String, String> = when (auth) {
        CustomAuth.BEARER -> mapOf("Authorization" to "Bearer $key")
        CustomAuth.X_API_KEY -> mapOf("x-api-key" to key)
        CustomAuth.API_KEY -> mapOf("api-key" to key)
    }

    /**
     * Which header this server takes the key in, learned from its own answer.
     *
     * The entry's model list is asked with Bearer first, then `x-api-key`, then `api-key` - the three shapes an
     * OpenAI-compatible gateway takes a key in - and only a 401 or a 403 - the two answers that mean the key rather than
     * the request - moves the request on to the next header; anything else (a network failure, a 404, a server with no
     * list) teaches nothing and leaves the entry as it was. Null means nothing was learned, so the entry keeps the header
     * it already had.
     *
     * Anthropic's own address is not asked: it speaks the Messages shape with its own headers, and its path is
     * untouched by this.
     */
    suspend fun detectAuth(entry: CustomAiEntry, key: String): CustomAuth? {
        // A locked header is his answer about his own gateway: asking the server which one it takes would be the app
        // choosing over him, so nothing is asked at all and the stored header stands.
        if (entry.authLocked) return null
        val base = CustomEndpoint.normalize(entry.baseUrl, allowHttpForTests) ?: return null
        if (isAnthropic(base)) return null
        val url = base.trimEnd('/') + "/models"
        for (auth in CustomAuth.entries) {
            val reply = runCatching {
                support.get(id, url, authHeader(auth, key) + ("Accept" to "application/json"))
            }
            if (reply.isSuccess) return auth
            val failure = (reply.exceptionOrNull() as? EngineException)?.failure
            if (failure !is EngineFailure.MissingKey) return null
        }
        return null
    }

    private suspend fun plainCall(
        system: String,
        text: String,
        maxTokens: Int,
        budget: PageBudget,
        entryId: String? = null,
    ): String {
        budget.spend()
        val entry = entryNamed(entryId)
        val base = CustomEndpoint.normalize(entry?.baseUrl ?: settings.current().customBaseUrl, allowHttpForTests)
            ?: throw EngineException(EngineFailure.Unavailable(id, "No server address configured"))
        val key = keys.getCustom(entry?.id.orEmpty()) ?: throw EngineException(EngineFailure.Unavailable(id, "No key"))
        val model = modelOf(entry)
        val body = buildJsonObject {
            put("model", s(model))
            put("max_tokens", n(maxTokens))
            put("messages", buildJsonArray {
                add(obj("role" to s("system"), "content" to s(system)))
                add(obj("role" to s("user"), "content" to s(text)))
            })
        }
        val reply = support.post(
            id, base.trimEnd('/') + "/chat/completions",
            authHeader(entry?.auth ?: CustomAuth.BEARER, key) + ("Content-Type" to "application/json"), body,
        )
        return contentOf(reply) ?: throw EngineException(EngineFailure.Malformed(id))
    }

    /**
     * One small request through the entry's own address, timed, to see that the key and model answer.
     *
     * The smallest call the OpenAI shape allows: one user turn, a handful of output tokens. It saves nothing, moves
     * nothing and switches nothing - it is a question, not a translation - and its failure is the same typed failure the
     * ring decides on, so the sheet and the switch can never disagree about what a failure means. Nothing about the key
     * or the reply is logged.
     */
    suspend fun testModel(entry: CustomAiEntry, key: String, model: String): Long {
        val base = CustomEndpoint.normalize(entry.baseUrl, allowHttpForTests)
            ?: throw EngineException(EngineFailure.Unavailable(id, "No server address configured"))
        if (model.isBlank()) throw EngineException(EngineFailure.Unavailable(id, "No model configured"))
        // A PLaMo Translate model refuses a chat prompt outright, so the test asks it the way a page asks it: one short
        // line to translate. A key that answers here is a key that answers on the page, instead of a working key being
        // reported as refused for answering the wrong question.
        val current = settings.current()
        val body = if (TranslationContract.plamoTranslate(model)) {
            plamoBody(model, listOf(PROBE_TEXT), current.defaultSourceLang, current.defaultTargetLang)
        } else {
            buildJsonObject {
                put("model", s(model))
                put("max_tokens", n(TEST_TOKENS))
                put("messages", buildJsonArray { add(obj("role" to s("user"), "content" to s("Reply with the single word OK."))) })
            }
        }
        val started = System.currentTimeMillis()
        support.post(
            id, base.trimEnd('/') + "/chat/completions",
            authHeader(entry.auth, key) + ("Content-Type" to "application/json"), body,
        )
        return System.currentTimeMillis() - started
    }

    /**
     * The models the entry's own server offers, from `GET {baseUrl}/models` with that entry's key.
     *
     * Only ever the entry's own address: the key is the user's, and it goes to the server he saved it for and nowhere
     * else. The reply is the OpenAI shape (`{"data":[{"id": "..."}]}`); a server that answers without one has no list,
     * which is a reason to keep typing the id by hand, not an error to hide. The list is sorted and capped so a server
     * with hundreds of models still gives a usable dropdown, and nothing about the request or the reply is logged.
     */
    /**
     * The addressing segment this entry's server puts in front of its model ids, read from its own list and nothing else.
     *
     * This is the one place a route teaches its shape. Null when the list cannot be read or teaches nothing - a mixed
     * list, a list of bare ids - and nothing is guessed in that case: the id he typed is kept exactly as it is. The call
     * is a list read, not a translation, so it is not a request the per-minute budget counts.
     */
    suspend fun routePrefix(entry: CustomAiEntry, key: String): String? {
        val base = CustomEndpoint.normalize(entry.baseUrl, allowHttpForTests) ?: return null
        val anthropic = isAnthropic(base)
        val reply = runCatching {
            support.get(
                id, base.trimEnd('/') + "/models",
                if (anthropic) anthropicHeaders(key) + ("Accept" to "application/json")
                else authHeader(entry.auth, key) + ("Accept" to "application/json"),
            )
        }.getOrNull() ?: return null
        val data = reply.at("data") as? JsonArray ?: return null
        val ids = data.mapNotNull { row ->
            row.at("id")?.asString()?.trim()?.takeIf { it.isNotEmpty() }
        }
        return RoutePrefix.learned(ids)
    }

    suspend fun listModels(entry: CustomAiEntry, key: String): List<ModelChoice> {
        val base = CustomEndpoint.normalize(entry.baseUrl, allowHttpForTests)
            ?: throw EngineException(EngineFailure.Unavailable(id, "No server address configured"))
        val anthropic = isAnthropic(base)
        val reply = support.get(
            id, base.trimEnd('/') + "/models",
            if (anthropic) anthropicHeaders(key) + ("Accept" to "application/json")
            else authHeader(entry.auth, key) + ("Accept" to "application/json"),
        )
        val data = reply.at("data") as? JsonArray
            ?: throw EngineException(EngineFailure.Unavailable(id, "This server has no model list"))
        // The prefix is decided per list, never per id. Gemini's OpenAI-compatible list answers "models/gemini-3.6-flash"
        // and every one of them carries it, so the whole list is shown without it; a vendor list (nvidia/..., google/...)
        // carries no such prefix on any id, so every id is shown exactly as returned. One id without it, and the list is
        // shown untouched: an id's interior is never edited, and what is shown is what a request sends.
        val rows = data.mapNotNull { row ->
            val id = row.at("id")?.asString()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            id to row
        }
        // What the provider says about thinking, per model, from this same reply: the only place it is ever read. A reply
        // without it writes nothing, so every rule stays exactly as it was.
        val caps = rows.mapNotNull { (modelId, row) -> capabilityOf(row, anthropic)?.let { modelId to it } }.toMap()
        runCatching { settings.setCustomThinkingCaps(entry.id, caps) }
        val prefix = RoutePrefix.learned(rows.map { it.first })
        return rows.mapNotNull { (id, row) ->
            val shown = RoutePrefix.shown(id, prefix)
            // The id is the one the provider gave us, so picking a row stores exactly what the route knows; the name is
            // that id without the segment the list repeats, which is all the hiding is for.
            ModelChoice(id, shown, if (anthropic) true else chatVerdict(row))
        }.distinctBy { it.id }.sortedBy { it.id }.take(MAX_LISTED)
    }

    /**
     * What one row of a model list says about turning that model's thinking off, in the provider's own terms.
     *
     * Anthropic's Models API carries `capabilities.thinking`: `types.disabled` supported is a documented disable, and
     * `types.between_tools` alone is its lowest setting. OpenRouter's list carries `reasoning.mandatory` (no off at all),
     * `supported_efforts` (which may include "none") and a default. Anything else, or a shape this does not recognise,
     * returns null and nothing is stored.
     */
    private fun flag(element: JsonElement?): Boolean = (element as? JsonPrimitive)?.booleanOrNull == true

    internal fun capabilityOf(row: JsonElement, anthropic: Boolean): String? {
        if (anthropic) {
            val thinking = row.at("capabilities")?.at("thinking") ?: return null
            val types = thinking.at("types")
            if (flag(types?.at("disabled")?.at("supported"))) return "off"
            if (flag(types?.at("between_tools")?.at("supported"))) return "reduce:between_tools"
            return null
        }
        val reasoning = row.at("reasoning") ?: return null
        if (flag(reasoning.at("mandatory"))) return "default"
        val efforts = (reasoning.at("supported_efforts") as? JsonArray)?.mapNotNull { it.asString() }.orEmpty()
        if (efforts.isEmpty()) return null
        if ("none" in efforts) return "off"
        val lowest = EFFORT_ORDER.indexOfFirst { it in efforts }
        return if (lowest < 0) null else "reduce:${EFFORT_ORDER[lowest]}"
    }

    /**
     * What the server says about a model answering chat: OpenRouter-shaped replies carry the modality it takes and
     * gives, and only a text-to-text model answers a chat request. Null when the reply says nothing, so the caller falls
     * back to the id's own shape.
     */
    private fun chatVerdict(row: JsonElement): Boolean? {
        val architecture = row.at("architecture") as? JsonObject ?: return null
        fun words(key: String): List<String>? {
            val array = architecture[key] as? JsonArray ?: return null
            return array.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        }
        val out = words("output_modalities") ?: return null
        val inputs = words("input_modalities")
        // Only a text-to-text model answers a chat request; one that gives audio or images (a music model, say) does not.
        // An image-in, text-out model still chats.
        val textOnly = out.size == 1 && out[0] == "text"
        val takesText = inputs == null || inputs.any { it == "text" || it == "image" }
        return textOnly && takesText
    }

    override suspend fun warmUp(src: Lang, tgt: Lang) {
        val base = baseUrl(settings.current()) ?: return
        lastBase = base
        support.warm(warmUrl)
    }

    /**
     * Walks the thinking ladder once, on a small sample, and answers what it found.
     *
     * The ladder is walked inside the page's own call today: the first translation of a model pays for it, and every
     * later one is answered from what the first learned. This is that walk, taken out of the page's path and run when
     * the key is saved, so the cost is paid at a moment he is already waiting and the page's first call is one request.
     *
     * The judgement is the translation path's own, not a second one: a degree that claims to stop the thinking and did
     * not is not that degree working; zero reported reasoning confirms the field; a provider that reports nothing about
     * reasoning leaves the question open and the field is taken as it comes. A server that refuses the field (400/422)
     * sends the walk to the next degree, and anything else - a network failure, a timeout, a 401, 403 or 429 - is
     * deferred, never written down as a refusal.
     *
     * Nothing is stored here: the caller writes the result, and only while the entry it probed is still the entry it
     * has.
     */
    suspend fun probeThinking(entry: CustomAiEntry, key: String, model: String): ThinkingProbeResult {
        val base = CustomEndpoint.normalize(entry.baseUrl.trim(), allowHttpForTests)
        val named = model.trim()
        if (base == null || key.isBlank() || named.isBlank()) return ThinkingProbeResult(deferred = true)
        val anthropic = isAnthropic(base)
        val url = if (anthropic) base.trimEnd('/') + "/messages" else CustomEndpoint.completionsUrl(base)
        val headers = if (anthropic) anthropicHeaders(key)
        else authHeader(entry.auth, key) + ("Content-Type" to "application/json")
        val ladder = ThinkingPolicy.ladder(
            CustomProvider.of(base), anthropic, named, settings.customThinkingCap(entry.id, named),
        )
        // Nothing to send is no verdict: a route whose ladder is empty, or whose only degree carries no field (a
        // documented "no control at all", like Claude's no-off row or Gemma), was never asked anything, and writing it
        // down as a model that refuses every control is a verdict about a question nobody asked. The page path sends a
        // plain request there and writes nothing either.
        if (ladder.none { it.fields.isNotEmpty() }) return ThinkingProbeResult(deferred = true)
        val turns = listOf(Turn("user", PROBE_SAMPLE))
        fun bodyFor(attempt: Attempt) = if (anthropic) {
            anthropicBody(named, PROBE_SYSTEM, turns, PROBE_TOKENS, attempt)
        } else {
            body(named, PROBE_SYSTEM, turns, PROBE_TOKENS, attempt)
        }
        var thinkingUnder: Attempt? = null
        for (ask in ladder) {
            val field = ask.fields.firstOrNull() ?: continue
            var withTemperature = true
            while (true) {
                val attempt = Attempt(field, withTemperature = withTemperature, state = ask.state, judged = ask.judged)
                val got = try {
                    support.post(id, url, headers, bodyFor(attempt))
                } catch (e: EngineException) {
                    val refused = e.failure as? EngineFailure.Unavailable
                    val badRequest = refused != null &&
                        (refused.reason.startsWith("HTTP 400") || refused.reason.startsWith("HTTP 422"))
                    // Anything that is not a 400 or a 422 is the call failing - a network failure, a timeout, a key the
                    // server would not take, a rate limit - and no verdict comes from it.
                    if (!badRequest) return ThinkingProbeResult(deferred = true)
                    val reason = refused!!.reason
                    // The page path's rule, unchanged: the field is what the server refused when the 400 names it, or
                    // when the request is not otherwise wrong. A 400 about the model, the key or the messages is the
                    // call failing, and walking the ladder on it would end in a refusal nobody established.
                    if (!(refusesField(reason, field.first) || !saysTheCallIsWrong(reason))) {
                        return ThinkingProbeResult(deferred = true)
                    }
                    // A server that refused the temperature carries the same degree once more without it, the way the
                    // page path's second attempt does.
                    if (withTemperature && refusesField(reason, "temperature")) {
                        withTemperature = false
                        continue
                    }
                    break
                }
                val thought = thoughtTokens(got)
                if (ask.judged && ask.state == ThinkingState.DISABLE && thought != null && thought > 0) {
                    // A degree the server accepted and the model thought under anyway: the next one is tried, and this
                    // one is kept as the field to write down if none of them stops it.
                    if (thinkingUnder == null) thinkingUnder = attempt
                    break
                }
                return ThinkingProbeResult(
                    "${ask.state}|${field.first}=${field.second}",
                    if (thought == 0) CustomAiEntry.THINKING_CONFIRMED else CustomAiEntry.THINKING_UNVERIFIED,
                )
            }
        }
        // Every degree was refused, or every judged one went on thinking: the first that answered is the field this
        // model accepts, written the way the page's own path writes it, and the model is not recorded as refused.
        thinkingUnder?.let { return ThinkingProbeResult(stillThinking(it), CustomAiEntry.THINKING_UNVERIFIED) }
        // A refusal is written only for a ladder whose degrees the reply judges: a documented control the server turned
        // down says nothing about whether the model keeps thinking, and the page path writes nothing for it either.
        return if (ladder.any { it.judged }) ThinkingProbeResult(CustomAiEntry.THINKING_REFUSED)
        else ThinkingProbeResult(deferred = true)
    }

    override suspend fun complete(c: Credential, system: String, turns: List<Turn>, maxOutputTokens: Int): String {
        // The id is sent exactly as it was parsed from the list - the request never edits one. Where a path needs the
        // server's addressing prefix, the request builds it and never doubles one that is already there.
        val model = c.model.ifBlank { settings.current().modelFor(id) }.trim()
        if (model.isBlank()) throw EngineException(EngineFailure.Unavailable(id, "No model configured"))
        val base = CustomEndpoint.normalize(c.baseUrl, allowHttpForTests) ?: baseUrl(settings.current())
            ?: throw EngineException(EngineFailure.Unavailable(id, "No server address configured"))
        lastBase = base
        // Anthropic's own API speaks its Messages shape, not Chat Completions: another path, other headers, another body
        // and another reply. Everything else about the call - the key, the address, the failures - is the same.
        val anthropic = isAnthropic(base)
        val url = if (anthropic) base.trimEnd('/') + "/messages" else CustomEndpoint.completionsUrl(base)
        val headers = if (anthropic) anthropicHeaders(c.key)
        else authHeader(c.auth, c.key) + ("Content-Type" to "application/json")
        fun request(attempt: Attempt) = if (anthropic) {
            anthropicBody(model, system, turns, maxOutputTokens, attempt)
        } else {
            body(model, system, turns, maxOutputTokens, attempt)
        }
        // A 400 that names the request (not the key) is the server refusing a field of ours. Fields it may refuse are
        // dropped one at a time, in this order: the thinking switch first, then temperature. Each step is at most one
        // more call, and a server that takes none of it is still asked once without either.
        // His switch decides, and the provider's own default is what "allow" means: when it is on, nothing about
        // thinking is sent at all.
        val provider = CustomProvider.of(base)
        // Which field turns this entry's thinking off is decided once per entry and remembered: the mechanism that was
        // found to work is sent, and nothing is probed again. Until one is found, the mechanisms are tried in order -
        // cheapest and most likely first - and the first one whose reply carries no reasoning at all is the winner.
        // What the catalogue already answers for this route and model is sent as it stands: one documented control, or
        // nothing where the provider documents no control at all. It is never replaced by a mechanism remembered for
        // another model on the same entry, and it is never probed - a documented field the server refuses is dropped
        // through the ordinary attempts below, and the entry is not written down as a model that keeps thinking.
        val cap = if (c.allowThinking || c.entryId.isBlank()) null else settings.customThinkingCap(c.entryId, c.model)
        // The degrees this route and model can be asked for, cheapest first. All of it is data: one documented value where
        // the provider names one, the table's row where it documents a family, the default row for an id nothing claims.
        val ladder = if (c.allowThinking) emptyList() else ThinkingPolicy.ladder(provider, anthropic, c.model, cap)
        // What this entry learned about this exact model: the degree that worked, or the fact that all of them were
        // refused. Per model, because one entry holds a dozen models and a control that stops one is a 400 on the next.
        val learnedHere = if (c.entryId.isBlank() || c.model.isBlank()) null else settings.customThinkingProfile(c.entryId, c.model)
        // The entry-wide field is the older, coarser memory: a mechanism it names is reused, but the entry-wide "every
        // mechanism was refused" is not - that was written when one answer covered a whole entry, and it would silence a
        // model this version has not tried yet. A refusal is remembered per model now.
        // A control this route documents for this exact model is not replaced by a mechanism remembered on the entry:
        // the provider's own answer for this model is the better evidence, and the remembered field was found on another
        // one. A result learned for this exact model still wins, because it was found on it.
        val documentedHere = ladder.size == 1 && !ladder.first().judged
        val remembered = learnedHere ?: c.thinkingMode?.takeIf {
            !c.allowThinking && !documentedHere && it != CustomAiEntry.THINKING_REFUSED
        }
        val rungs: List<Rung> = when {
            c.allowThinking -> emptyList()
            remembered == CustomAiEntry.THINKING_REFUSED -> emptyList()
            remembered != null -> listOfNotNull(decodeRung(remembered))
            else -> ladder.mapNotNull { ask -> ask.fields.firstOrNull()?.let { Rung(ask.state, it, ask.judged) } }
        }
        val attempts = buildList {
            for (rung in rungs) add(Attempt(rung.field, withTemperature = true, state = rung.state, judged = rung.judged))
            add(Attempt(null, withTemperature = true))
            add(Attempt(null, withTemperature = false))
        }
        var reply: JsonElement? = null
        var refusal: EngineException? = null
        var won: Pair<String, JsonElement>? = null
        var evidence: String? = null
        // A reply a degree produced without stopping the thinking: it is not that degree working, but it is an answer,
        // and it is kept while the walk goes on for one that does stop it. It is the page's answer when no degree stops
        // it, so a translation the model already wrote is never thrown away for having thought first.
        var candidate: Pair<Attempt, JsonElement>? = null
        // The attempt that answered: the field it carried, if any, and what that field claimed - the difference between
        // a control that worked and one the server dropped.
        var used: Attempt? = null
        for ((index, attempt) in attempts.withIndex()) {
            // With an answer in hand a field-less attempt has nothing left to rescue: it is there for a server that
            // refused every field, and this one accepted at least one. Asking anyway would spend the page's slowest
            // request to learn nothing.
            if (attempt.thinking == null && candidate != null) break
            try {
                val got = support.post(id, url, headers, request(attempt))
                // A field the server accepted is not a field that worked: the model may have thought anyway, and the
                // reply says so in its usage. That counts as a failure, and the next mechanism is tried.
                val thought = thoughtTokens(got)
                // A degree that claims to stop the thinking and did not is not that degree working: the next one is
                // tried. A degree that claims less (a lower effort) is taken as it stands - it never promised off.
                if (attempt.thinking != null && attempt.judged && attempt.state == ThinkingState.DISABLE && thought != null && thought > 0) {
                    // Kept as the candidate before the next degree is tried: the degree failed, the reply did not. The
                    // first one that answered is the one kept - it is the cheapest field of the ladder, and the degrees
                    // after it add nothing once the model has thought under the first.
                    if (candidate == null && usable(got, anthropic)) candidate = attempt to got
                    continue
                }
                if (attempt.thinking != null) {
                    won = attempt.thinking
                    // How it was judged is part of the answer: a provider that reported zero reasoning confirmed the
                    // field worked, and one that said nothing about reasoning left the question open.
                    evidence = if (thought == 0) CustomAiEntry.THINKING_CONFIRMED else CustomAiEntry.THINKING_UNVERIFIED
                }
                used = attempt
                reply = got
                break
            } catch (e: EngineException) {
                val refused = e.failure as? EngineFailure.Unavailable
                // A 400 or a 422 on a request whose only addition is the thinking field is that field being refused:
                // servers spell "I do not take this parameter" both ways - NVIDIA answers a control it does not know
                // with a bare 400 and a top-level enable_thinking with a 422. Anything else is the call failing, and
                // asking again without the field would spend a request learning nothing.
                val refusedField = refused != null &&
                    (refused.reason.startsWith("HTTP 400") || refused.reason.startsWith("HTTP 422"))
                if (refused == null || !refusedField) throw e
                // Only a 400 about a field of ours is that field being refused: the next mechanism is tried, and only
                // when every one of them is refused is the entry marked as a model that keeps thinking. A 400 about
                // anything else - the model, the key, the messages - is the call failing, and asking again without the
                // field would spend a request learning nothing.
                // The field this attempt could have had refused: the thinking control, else the temperature it carries.
                // With nothing left to drop the call fails as it stands, after what the probe found is written down.
                val field = attempt.thinking?.first ?: if (attempt.withTemperature) "temperature" else null
                if (field == null) { refusal = e; break }
                // A 400 that names the request is the server refusing a field of ours. So is a bare one on a request whose
                // only addition is the thinking field: NVIDIA answers a control it does not take with "Invalid request"
                // and nothing else, and a page is not worth failing over a field the app added for its own reasons.
                val dropped = refusesField(refused.reason, field) ||
                    (attempt.thinking != null && !saysTheCallIsWrong(refused.reason))
                if (!dropped) throw e
                refusal = e
            }
        }
        // No degree stopped the thinking, but one of them answered: that reply is the page's answer, and it is better
        // than the field-less attempt it replaces - same page, one less request, and the model's own thinking was
        // already paid for.
        val kept = candidate
        if (reply == null && kept != null) {
            used = kept.first
            reply = kept.second
            evidence = CustomAiEntry.THINKING_UNVERIFIED
        }
        // What the probe found is written down before the call is allowed to fail: a server that refused every
        // mechanism is exactly the case the sheet has to say something about, and the entry must not stay blank because
        // the call threw on its way out.
        val learnedFromTable = rungs.any { it.judged }
        // What was learned, as one value: the field that stopped the thinking, or the field this model accepts and
        // thinks under anyway - a different outcome from a server that refused it, and written down as such so the next
        // page sends that one field once instead of walking the ladder again.
        val found = won?.let { (k, v) -> "${used?.state ?: ThinkingState.UNKNOWN}|$k=$v" }
            ?: kept?.first?.let { stillThinking(it) }
        if (c.entryId.isNotBlank() && learnedFromTable) {
            settings.setCustomThinkingMode(
                c.entryId,
                found ?: CustomAiEntry.THINKING_REFUSED,
                if (found == null) null else evidence,
            )
        }
        // Per model too, so a second model on the same entry is not answered with what the first one refused.
        if (c.entryId.isNotBlank() && c.model.isNotBlank() && learnedFromTable) {
            val learned = found ?: if (reply != null) CustomAiEntry.THINKING_REFUSED else null
            if (learned != null) settings.setCustomThinkingProfile(c.entryId, c.model, learned)
        }
        val answer = reply ?: throw refusal!!
        if (anthropic) {
            // A reply cut at the cap says so in stop_reason; the text behind it is incomplete either way.
            stopAtCap(answer.at("stop_reason")?.asString(), model, maxOutputTokens, thoughtTokens(answer))
            return anthropicContent(answer) ?: throw EngineException(EngineFailure.Malformed(id))
        }
        // A server that cut the reply at max_tokens says so in choices[0].finish_reason; the content behind it is a
        // truncated array, so the cut is read before the parse rather than becoming a repair call cut the same way.
        stopAtCap(answer.at("choices")?.at(0)?.at("finish_reason")?.asString(), model, maxOutputTokens, thoughtTokens(answer))
        return contentOf(answer) ?: throw EngineException(EngineFailure.Malformed(id))
    }

    /**
     * The text of the reply.
     *
     * The reply is read from `choices[0].message.content`, as every OpenAI-compatible server writes it. Some
     * servers write that content as a list of parts instead of a string, so the text of the text parts is joined.
     */
    private fun contentOf(reply: JsonElement): String? {
        val content = reply.at("choices")?.at(0)?.at("message")?.at("content") ?: return null
        if (content is JsonArray) {
            val text = content.mapNotNull { part ->
                val o = part as? JsonObject ?: return@mapNotNull null
                if ((o["type"]?.asString() ?: "text") != "text") return@mapNotNull null
                o["text"]?.asString()
            }.joinToString("")
            return text.ifEmpty { null }
        }
        return content.asString()
    }

    companion object {
        /** What one translated line may need: the line, plus the room a model takes to say it. */
        private const val ONE_LINE_TOKENS = 96

        /** What separates a page's lines in the pair contract's one call: a token the engine leaves alone, measured. */

        /**
         * The one sample a thinking probe asks for.
         *
         * A question with a small amount of work in it: a model that thinks says so in its usage, and one that does not
         * answers at once. The probe is not a translation, so the sample carries none of the page's text.
         */
        private const val PROBE_SAMPLE =
            "A train leaves at 14:47 and the trip takes 96 minutes. Reply with the arrival time only, as HH:MM."

        /** The probe's own instruction, short on purpose: the sample is the request and nothing else is asked of it. */
        private const val PROBE_SYSTEM = "You answer one short question. Reply with the answer only."

        /** Enough room for a model that thinks before it answers, so a degree is judged on its reply and not on a cut. */
        private const val PROBE_TOKENS = 256

        /** Two characters a token, the same rough measure the JSON contract uses for its own budget. */
        private const val CHARS_PER_TOKEN = 2

        /** The most requests one page may make, across every shape and the per-line fallback. His number, not a setting. */
        internal const val MAX_REQUESTS_PER_PAGE = 28

        /** The reply ceiling for one page: what the JSON contract asks a provider for, [LlmContract.MAX_OUTPUT_TOKENS]. */
        private const val MAX_PAGE_TOKENS = 8192

        /** How many model ids one entry's dropdown may hold: a server with hundreds still gives a list you can use. */
        const val MAX_LISTED = 500

        /** What a test call may write: the point is a reply, not an answer. */
        private const val TEST_TOKENS = 8
    }

    /** The element at [key] of an object, or at [index] of a list. */
    private fun JsonElement.at(key: String): JsonElement? = (this as? JsonObject)?.get(key)
    private fun JsonElement.at(index: Int): JsonElement? = (this as? JsonArray)?.getOrNull(index)
    private fun JsonElement.asString(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonElement.asNumber(): Long? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.contentOrNull?.toLongOrNull()

    /** The Chat Completions request: the model, the system prompt, the turns as plain text messages. */
    /**
     * For tests: an address that stands in for Anthropic's own, so the Messages path can be exercised against a local
     * server. Null in the app, where the address alone decides.
     */
    var anthropicBaseForTests: String? = null

    /** Anthropic's own API, by its address: it is the one provider here that does not speak Chat Completions. */
    private fun isAnthropic(base: String): Boolean =
        CustomProvider.of(base) == CustomProvider.CLAUDE || anthropicBaseForTests?.let { base.startsWith(it) } == true

    private fun anthropicHeaders(key: String): Map<String, String> = mapOf(
        "x-api-key" to key,
        "anthropic-version" to ANTHROPIC_VERSION,
        "Content-Type" to "application/json",
    )

    /**
     * The Messages body, as Anthropic documents it: the model, a required max_tokens, the system prompt in its own
     * field, and the turns as messages whose content is a list of text blocks. There is no system role in messages.
     */
    private fun anthropicBody(model: String, system: String, turns: List<Turn>, maxOutputTokens: Int, attempt: Attempt) = buildJsonObject {
        put("model", s(model))
        put("max_tokens", n(maxOutputTokens))
        if (attempt.withTemperature) put("temperature", n(0.2))
        attempt.thinking?.let { (key, value) -> put(key, value) }
        put("system", s(system))
        put("messages", buildJsonArray {
            for (t in turns) add(
                obj(
                    "role" to s(t.role),
                    "content" to buildJsonArray { add(obj("type" to s("text"), "text" to s(t.text))) },
                ),
            )
        })
    }

    /** The text of a Messages reply: its content blocks of type "text", joined. */
    private fun anthropicContent(reply: JsonElement): String? {
        val blocks = reply.at("content") as? JsonArray ?: return null
        val text = blocks.mapNotNull { block ->
            val o = block as? JsonObject ?: return@mapNotNull null
            if ((o["type"]?.asString() ?: "text") != "text") return@mapNotNull null
            o["text"]?.asString()
        }.joinToString("")
        return text.ifEmpty { null }
    }

    /**
     * What one attempt at a call carries: the provider's thinking switch when it is being sent, and whether
     * `temperature` goes with it. A field a server refuses is dropped by trying again with a narrower one.
     */
    private data class Attempt(
        val thinking: Pair<String, JsonElement>?,
        val withTemperature: Boolean,
        /** What this attempt's field claims; [ThinkingState.UNKNOWN] on an attempt that carries none. */
        val state: ThinkingState = ThinkingState.UNKNOWN,
        /** Whether the reply decides if this attempt's degree worked: true for a table row, false for a documented one. */
        val judged: Boolean = false,
    )

    /**
     * The field that asks a provider to skip the model's own thinking for a translation call, or null when there is
     * none to send.
     *
     * Translating a bubble needs no reasoning, and on a model that thinks first the reasoning is billed against the
     * same `max_tokens` ceiling as the answer: his five-line page was cut at 420 tokens that the model spent thinking.
     * Every provider spells the switch differently, and a server that does not know the field answers 400, which is
     * why the caller drops it and asks again rather than trusting the table.
     *
     * One place on purpose: a per-key "allow the model to think" switch, if he ever wants one, turns this off here and
     * nothing else in the call path moves.
     */
    /** Records on the entry that its server refused the thinking-off field, once: a second call writes nothing. */
    private suspend fun rememberThinkingRefused(entryId: String) {
        if (entryId.isBlank()) return
        if (settings.current().customKeys.firstOrNull { it.id == entryId }?.thinkingRefused == true) return
        settings.setCustomThinkingRefused(entryId)
    }

    /**
     * Every mechanism a provider might accept, cheapest and most likely first. The order is per provider, never one
     * generic list: a server that takes "reasoning_effort" and one that takes the chat template's switch are different
     * families, and a mechanism is only believed when the reply comes back with no reasoning in it.
     */
    /**
     * The fields that can turn a model's thinking off, per route, in the order they are tried.
     *
     * Each provider documents its own way of saying it, and the wire protocol decides which one is even possible: this
     * app speaks Chat Completions for every OpenAI-compatible route and Messages for Claude, so a shape that belongs to
     * another endpoint is not here at all. Where the documentation says a model cannot be turned off, the field is
     * still offered, because a 400 is how a server says so - the probe then moves on and, if nothing works, records
     * that this model keeps thinking instead of pretending otherwise.
     *
     * - Claude, Messages API: `thinking: {"type": "disabled"}`
     *   (https://docs.anthropic.com/en/docs/build-with-claude/extended-thinking).
     * - DeepSeek, its own OpenAI-format endpoint: `thinking: {"type": "disabled"}` is the documented toggle
     *   (https://api-docs.deepseek.com/guides/thinking_mode/). Its Responses-format shape, `reasoning: {"effort":
     *   "none"}`, belongs to an endpoint this app does not call, and neither shape is sent to a server he typed just
     *   because the model's name says DeepSeek.
     * - OpenRouter: `reasoning: {"enabled": false}`, then `reasoning: {"effort": "none"}`
     *   (https://openrouter.ai/docs/guides/best-practices/reasoning-tokens). `reasoning.exclude` only hides the
     *   reasoning from the reply, so it is not here: hiding is not turning off.
     * - Gemini through its OpenAI-compatible endpoint: `reasoning_effort: "none"`, which turns thinking off on the 2.5
     *   models only, then `"minimal"` (https://ai.google.dev/gemini-api/docs/openai). Gemini 3 and 4 cannot be turned
     *   off at all.
     * - OpenAI's own models: `reasoning_effort: "none"`, then `"minimal"`
     *   (https://developers.openai.com/docs/guides/reasoning). Some models reject `none` with a 400 - the GPT-6.2 pair
     *   do, and 6.1 Sol rejects `minimal` too - which is what the 400 path below is for.
     * - Grok: `reasoning_effort: "none"` turns reasoning off on grok-4.3 only; the other models return a 400, and the
     *   levels below it reduce reasoning without turning it off.
     * - A server he typed: nothing is documented for it, so the fields are the ones measured on the live endpoint, in
     *   the order they were measured - `reasoning_effort: "none"` gave a clean answer on both models that think, the
     *   chat template's own switch was clean on one and left the other writing several answers at once.
     */
    internal fun thinkingCandidates(
        provider: CustomProvider,
        anthropic: Boolean,
        model: String = "",
        cap: String? = null,
    ): List<Pair<String, JsonElement>> = ThinkingPolicy.ask(provider, anthropic, model, cap).fields

    /** The Gemini route's ladder for a model, from the one place every route's controls live. */
    internal fun geminiThinking(model: String): List<Pair<String, JsonElement>> = ThinkingPolicy.gemini(model).fields

    /**
     * Whether a 400 is about a field of ours rather than about the call.
     *
     * A server that names the field it refused is unambiguous. One that says only that it did not recognise a field or a
     * parameter is taken at its word too - the field it was just sent is the only one this app added. Anything else (an
     * unknown model, a bad key, a malformed message) is the call failing, and is not retried without the field.
     */
    internal fun refusesField(reason: String, field: String): Boolean {
        if (reason.contains(field, ignoreCase = true)) return true
        return Regex(
            "unknown (field|parameter)|unsupported (field|parameter)|unrecognized|unexpected (field|parameter)|" +
                "invalid (field|parameter)|extra (field|input)|not supported",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(reason)
    }

    /**
     * One degree of the ladder: what it claims ([state]), the field it is sent as, and whether the reply judges it.
     *
     * A degree a route documents for this exact model is taken at its word ([judged] false). A table row names a family,
     * so its answer is read: a degree that claims to stop the thinking and did not is not that degree working.
     */
    internal data class Rung(
        val state: ThinkingState,
        val field: Pair<String, JsonElement>,
        val judged: Boolean = false,
        /** Whether this is the field a model accepted and thought under anyway: sent once, taken as it comes. */
        val stillThinking: Boolean = false,
    )

    /**
     * A remembered degree, read back from "STATE|key=<json>", or from the older "key=<json>" which carried no state.
     *
     * An older value reads as [ThinkingState.UNKNOWN] - taken as it stands and not judged by the reply - because that is
     * what it meant when it was written: a field the server accepted, with nothing said about whether it worked.
     */
    internal fun decodeRung(stored: String): Rung? {
        // A value written for a model that accepted the field and thought anyway carries its marker first, so it reads
        // back as the same one field and is sent without being judged again.
        val still = stored.startsWith(CustomAiEntry.THINKING_STILL + "|")
        val body = if (still) stored.substring(CustomAiEntry.THINKING_STILL.length + 1) else stored
        val bar = body.indexOf('|')
        val state = if (bar > 0) ThinkingState.entries.firstOrNull { it.name == body.substring(0, bar) } else null
        val field = decodeThinking(if (state != null) body.substring(bar + 1) else body) ?: return null
        return Rung(state ?: ThinkingState.UNKNOWN, field, stillThinking = still)
    }

    /**
     * The value written for a model that took the thinking-off field and went on thinking: the field itself, marked so
     * it is not read as a control that worked and not as a server that refused one.
     */
    private fun stillThinking(attempt: Attempt): String? {
        val field = attempt.thinking ?: return null
        return "${CustomAiEntry.THINKING_STILL}|${attempt.state}|${field.first}=${field.second}"
    }

    /**
     * Whether a 400 is about the call rather than about a field of ours: it names the model, the messages or the key.
     *
     * NVIDIA answers a control it does not take with "Invalid request" and no field named, so on a request whose only
     * addition is the thinking field, the field is what it refused - and so is a 400 that names another field we added
     * (temperature). A 400 that names the model or the messages is the call failing, and asking again without the field
     * would spend a request learning nothing.
     */
    private fun saysTheCallIsWrong(reason: String): Boolean {
        val said = reason.removePrefix("HTTP 400").lowercase()
        return listOf("model", "message", "api key", "api_key", "unauthorized", "not found").any { it in said }
    }

    /**
     * Whether a reply is an answer a page can use: it carries text, and it was not cut at the reply cap.
     *
     * A cut reply is not a candidate, because the text behind it is incomplete and the call must report the cut the way
     * it always has.
     */
    private fun usable(reply: JsonElement, anthropic: Boolean): Boolean {
        val cut = if (anthropic) reply.at("stop_reason")?.asString()
        else reply.at("choices")?.at(0)?.at("finish_reason")?.asString()
        if (cut == "length" || cut == "max_tokens") return false
        return if (anthropic) anthropicContent(reply) != null else contentOf(reply) != null
    }

    /** A remembered mechanism, read back from "key=<json>". */
    internal fun decodeThinking(stored: String): Pair<String, JsonElement>? {
        val cut = stored.indexOf('=')
        if (cut <= 0) return null
        val key = stored.substring(0, cut)
        val value = runCatching { Json.parseToJsonElement(stored.substring(cut + 1)) }.getOrNull() ?: return null
        return key to value
    }

    /**
     * The one field a call sends when it has no entry to remember a probe on: the first of its route's own list, which
     * is the shape that route documents for turning thinking off. A server that refuses it is asked again without it.
     */
    internal fun thinkingOff(
        provider: CustomProvider,
        anthropic: Boolean,
        model: String = "",
        cap: String? = null,
    ): Pair<String, JsonElement>? = thinkingCandidates(provider, anthropic, model, cap).firstOrNull()

    /**
     * How much of the reply the model spent thinking, when the provider says: OpenRouter and the OpenAI-compatible
     * servers report it under `usage.completion_tokens_details.reasoning_tokens`, Anthropic under its own usage.
     * Null when the provider says nothing, which is not the same as zero.
     */
    private fun thoughtTokens(reply: JsonElement): Int? =
        reply.at("usage")?.at("completion_tokens_details")?.at("reasoning_tokens")?.asNumber()?.toInt()
            ?: reply.at("usage")?.at("output_tokens_details")?.at("thinking_tokens")?.asNumber()?.toInt()
            ?: thoughtText(reply)

    /**
     * Thinking the reply carries as text rather than as a count.
     *
     * Several compatible routes - the ones hosting Qwen among them - write the model's reasoning into the message as
     * `reasoning_content` and say nothing about it in `usage`. Without this a mechanism would be credited on those
     * routes for a reply that plainly thought, because the only place the count could have come from was empty. An
     * empty or blank field is no evidence and stays null; the number is not a count here, only the fact that there was
     * something, which is all the probe asks.
     */
    private fun thoughtText(reply: JsonElement): Int? {
        val message = reply.at("choices")?.at(0)?.at("message") ?: return null
        val text = message.at("reasoning_content")?.asString() ?: message.at("reasoning")?.asString() ?: return null
        return if (text.isBlank()) null else 1
    }

    private fun body(model: String, system: String, turns: List<Turn>, maxOutputTokens: Int, attempt: Attempt) = buildJsonObject {
        put("model", s(model))
        put("max_tokens", n(maxOutputTokens))
        if (attempt.withTemperature) put("temperature", n(0.2))
        attempt.thinking?.let { (key, value) -> put(key, value) }
        put("messages", buildJsonArray {
            add(obj("role" to s("system"), "content" to s(system)))
            for (t in turns) add(obj("role" to s(t.role), "content" to s(t.text)))
        })
    }
}

/**
 * The tokens a shape refusal is reported with. The UI reads each of them as its own sentence in the app's language: what
 * came back was not a translation, did not keep the shape it was asked for, had the wrong number of lines, or no shape
 * worked at all. The prefix keeps them apart from a provider's own sentence, which is never translated.
 */
/**
 * What a thinking probe found, before the caller decides whether to write it down.
 *
 * [degree] is the value the entry stores for a degree that worked: the state and the field, in the same form the
 * translation path writes it, or [CustomAiEntry.THINKING_REFUSED] when the model takes none of the controls the app
 * knows, or the "still thinking" form for a model that accepts one and thinks under it anyway. [evidence] is how the
 * reply judged it: [CustomAiEntry.THINKING_CONFIRMED] when the provider reported zero reasoning, and
 * [CustomAiEntry.THINKING_UNVERIFIED] when it reported nothing about reasoning at all.
 *
 * [deferred] is the third answer and not a verdict: the probe could not be made - no network, a timeout, a key the server
 * would not take, a rate limit - so nothing is written and the entry keeps no result. Its next translation walks the
 * ladder as the last resort, exactly as an entry that was never probed does.
 */
data class ThinkingProbeResult(
    val degree: String? = null,
    val evidence: String? = null,
    val deferred: Boolean = false,
)

internal const val REASON_NOT_A_TRANSLATION = "contract:not-a-translation"
internal const val REASON_SHAPE_NOT_KEPT = "contract:shape-not-kept"
internal const val REASON_LINE_COUNT = "contract:line-count"
internal const val REASON_NO_SHAPE_WORKED = "contract:no-shape-worked"

/**
 * The shape is locked, so this is as far as the page gets: no other shape was tried, because the lock is his answer that
 * the app must not choose for him. The sentence says so, and says the lock can be opened.
 */
internal const val REASON_SHAPE_LOCKED = "contract:locked"

/** The probe's own text: four words that name themselves, so no answer to it can be mistaken for a page's line. */
internal const val PROBE_TEXT = "Panelglass shape probe: the lamp is on the table."
internal const val PROBE_IMAGE = "probe"

/** The effort levels a provider's list can name, cheapest first: the lowest one present is the one asked for. */
internal val EFFORT_ORDER = listOf("minimal", "low", "medium", "high", "xhigh", "max")
