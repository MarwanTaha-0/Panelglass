package com.smnexstudio.panelglass.core.engine

import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.secure.SecureKeyStore
import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.engine.llm.GeminiEngine
import com.smnexstudio.panelglass.core.engine.llm.OpenRouterEngine
import com.smnexstudio.panelglass.core.engine.local.LocalEngines
import com.smnexstudio.panelglass.core.engine.local.LocalModel
import com.smnexstudio.panelglass.core.engine.mt.DeepLEngine
import com.smnexstudio.panelglass.core.engine.mt.GoogleTranslateEngine
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.CustomEndpoint
import com.smnexstudio.panelglass.core.model.TranslateRequest
import com.smnexstudio.panelglass.core.model.TranslatedItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** Either a usable engine or a typed failure the UI can act on. */
sealed class EngineResolution {
    class Ready(val engine: TranslationEngine) : EngineResolution()
    class Failed(val failure: EngineFailure) : EngineResolution()
}

/** One translation call's outcome, with the engine that answered and how long it took. */
class TranslationOutcome(val engine: EngineId, val items: List<TranslatedItem>, val elapsedMs: Long)

/**
 * The provider the user selected in Settings, checked against the key store. The choice is explicit and never
 * changed behind the user's back: a selected provider without a key is a [EngineFailure.MissingKey] the UI turns
 * into "add key", not a silent switch to something else. Only the on-device model needs nothing.
 */
@Singleton
class EngineRegistry @Inject constructor(
    private val locals: LocalEngines, gemini: GeminiEngine, custom: CustomOpenAiEngine, deepL: DeepLEngine,
    google: GoogleTranslateEngine, openRouter: OpenRouterEngine,
    private val keys: SecureKeyStore,
    private val settings: SettingsRepository,
) : EngineResolver {
    private val engines: Map<EngineId, TranslationEngine> =
        (listOf(gemini, custom, deepL, google, openRouter) + locals.all).associateBy { it.id }

    // Not read anywhere yet; kept as the list every engine, for a settings screen or a diagnostic that walks them.
    val all: List<TranslationEngine> get() = EngineId.entries.mapNotNull { engines[it] }

    operator fun get(id: EngineId): TranslationEngine = engines.getValue(id)

    /**
     * Which engines have a key. The Custom AI engine answers about his own entries: it has one when any of them does,
     * which is what the row's chip and the picker ask about.
     */
    fun observeKeys(): Flow<Set<EngineId>> =
        combine(keys.observeKeyPresence(), keys.observeCustomKeys()) { engines, custom ->
            if (custom.isEmpty()) engines - EngineId.CUSTOM else engines + EngineId.CUSTOM
        }

    suspend fun hasKey(id: EngineId): Boolean = if (id == EngineId.CUSTOM) anyCustomKey() else keys.get(id) != null

    suspend fun setKey(id: EngineId, key: String?) = keys.set(id, key)

    /** Which of his Custom AI entries hold a saved key, by entry id: what each row's chip and the section's notes read. */
    fun observeCustomKeyPresence(): Flow<Set<String>> = keys.observeCustomKeys()

    /** Saves the key of one of his entries. */
    suspend fun setCustomKey(entryId: String, key: String?) = keys.setCustom(entryId, key)

    /** One entry's saved key, for the model list its own server answers with. */
    suspend fun customKey(entryId: String): String? = keys.getCustom(entryId)

    /** Forgets one entry's key, leaving his other keys and his order alone. */
    suspend fun deleteCustomKey(entryId: String) = keys.deleteCustom(entryId)

    /** The model the Custom AI engine runs: the one its entry names, or the single model of an older version. */
    private fun modelInUse(s: Settings, id: EngineId): String =
        if (id == EngineId.CUSTOM) s.customKeyInUse()?.model?.takeIf { it.isNotBlank() } ?: s.modelFor(id) else s.modelFor(id)

    /** The address the Custom AI engine calls: the one its entry names, or the single address of an older version. */
    private fun customAddress(s: Settings): String? =
        s.customKeyInUse()?.baseUrl?.let { CustomEndpoint.normalize(it) } ?: CustomEndpoint.normalize(s.customBaseUrl)

    /** Whether any of his own keys is saved; the single key an older version kept counts until a start moves it. */
    private suspend fun anyCustomKey(): Boolean =
        keys.get(EngineId.CUSTOM) != null || keys.observeCustomKeys().first().isNotEmpty()

    /** The engine the reader translates pages with: the browsing choice in Settings. */
    override suspend fun resolveSelected(): EngineResolution = resolve(settings.current().readerEngineId)

    override suspend fun resolve(id: EngineId): EngineResolution {
        val engine = engines[id] ?: return EngineResolution.Failed(EngineFailure.Unavailable(id, "Unknown engine"))
        // A planned engine (still stored from an older version, or pinned by a launch intent) is not offered: say so
        // rather than switch to another provider behind the user's back.
        if (!id.offered) return EngineResolution.Failed(EngineFailure.Unavailable(id, "Not offered yet; pick Gemini, Google Translate or an on-device model"))
        if (id.needsKey && !hasKey(id)) return EngineResolution.Failed(EngineFailure.MissingKey(id))
        // An on-device model the phone cannot hold: refused here, with the memory it asks for, rather than started and
        // left to run out of memory on the first page. The picker hides these, but a restored backup can still name one.
        val local = LocalModel.of(id)
        if (local != null && !locals.fits(local)) {
            return EngineResolution.Failed(EngineFailure.Unavailable(id, "Needs ${local.minRamGb} GB of RAM"))
        }
        val current = settings.current()
        if (id.hasModel && modelInUse(current, id).isBlank()) {
            return EngineResolution.Failed(EngineFailure.Unavailable(id, "No model configured"))
        }
        // The user's own server: without a usable HTTPS address there is nothing to call.
        if (id == EngineId.CUSTOM && customAddress(current) == null) {
            return EngineResolution.Failed(EngineFailure.Unavailable(id, "No server address configured"))
        }
        return EngineResolution.Ready(engine)
    }

    /**
     * What a page's translation depends on besides the engine's name: the model the user named for it, the address a
     * Custom AI server answers at, the context mode and how many lines of context it carries. Part of the patch-cache
     * key, so changing any of them draws the page again instead of serving what the old setting produced.
     */
    suspend fun profileKey(id: EngineId, entryId: String? = null): String {
        val s = settings.current()
        // A named entry answers for the profile when the caller names one: a chapter's ladder moves off a model mid-run,
        // and the key has to stay on the entry the run started on rather than follow the one answering now.
        val named = entryId?.let { want -> s.customKeys.firstOrNull { it.id == want } }
        val model = if (id.hasModel) named?.model?.takeIf { it.isNotBlank() } ?: modelInUse(s, id) else ""
        val server = if (id == EngineId.CUSTOM) {
            named?.baseUrl?.let { CustomEndpoint.normalize(it) } ?: customAddress(s).orEmpty()
        } else {
            ""
        }
        return listOf(model, server, s.contextMode.name, s.contextLines.toString()).joinToString("|")
    }

    /**
     * Translates with the engine the reader is set to (the browsing choice); rate limits back off and retry, everything
     * else surfaces typed.
     */
    suspend fun translate(req: TranslateRequest): TranslationOutcome = translate(req, settings.current().readerEngineId)

    /**
     * Translates with [id] whatever the reader is set to: Settings' Try box tests the choice it is on, and a batch
     * names its own engine through the request's config rather than through the browsing choice.
     */
    suspend fun translate(req: TranslateRequest, id: EngineId): TranslationOutcome {
        val engine = when (val r = resolve(id)) {
            is EngineResolution.Ready -> r.engine
            is EngineResolution.Failed -> throw EngineException(r.failure)
        }
        val started = System.currentTimeMillis()
        var attempt = 0
        while (true) {
            try {
                return TranslationOutcome(engine.id, engine.translate(req), System.currentTimeMillis() - started)
            } catch (e: EngineException) {
                val wait = EngineRetry.delayFor(e.failure, ++attempt) ?: throw e
                // A wait the provider asked for, not a stalled engine: the stage watchdog is told so it does not charge
                // this time against the reader's cap and fail a page that was only obeying a Retry-After.
                ProviderWait.during(wait)
            }
        }
    }
}

/** The part of the registry other layers depend on; lets tests substitute fakes. */
interface EngineResolver {
    suspend fun resolveSelected(): EngineResolution
    suspend fun resolve(id: EngineId): EngineResolution
}
