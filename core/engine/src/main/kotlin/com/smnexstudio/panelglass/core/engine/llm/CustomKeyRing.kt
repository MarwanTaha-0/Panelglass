package com.smnexstudio.panelglass.core.engine.llm

import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.secure.SecureKeyStore
import com.smnexstudio.panelglass.core.engine.KeyBlocks
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.KeyTrouble
import com.smnexstudio.panelglass.core.model.KeyWalk
import com.smnexstudio.panelglass.core.model.maySwitchKey

/**
 * The walk over the user's own Custom AI keys.
 *
 * Two things are separate and this is where they meet. His **order** is the list he arranged, and nothing here ever
 * reorders it. What the app translates with is the **selection**, which is one entry's id: he sets it himself, and with
 * auto-switch on this walk moves on to the next key in his order when a key is the reason a call failed. The walk reads
 * the selection and never writes it: a page's failure inside a batch goes back to the ladder that owns where the batch
 * moves ([com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator] writes the pointer there), and the end of
 * the run puts his own pick back. So a switch moves a pointer through the order, and nothing here rewrites the order.
 * In the reader, where no ladder owns the pointer, the key that answered is remembered for the rest of the session so
 * the pages after it do not ask a dead key first ([readerFailover]); that memory is never stored.
 *
 * One request tries the key it starts on, and with auto-switch on the rest of the order by his rule ([KeyWalk]): one
 * step forward from where it started, then a step back to the key the run already worked with, and two forward past the
 * ones that may not be tried. Each key is asked at most once per call, whatever the clock does to a limit window, and
 * always with the same request: a key that dies mid-run costs the page's next key, not the page.
 * A failure that is not about the key stops the walk where it is ([maySwitchKey]) - a busy provider, a dropped
 * connection or a request of ours the provider would not take would fail the same way on every key, and walking his keys
 * would spend all of them on one bad day. When every key has been tried the failure carries each one's own reason.
 */
class CustomKeyRing(
    private val settings: SettingsRepository,
    private val keys: SecureKeyStore,
    /** Which of his keys may not be tried, and until when. One for the process, so a page and the pass beside it agree. */
    private val blocks: KeyBlocks = KeyBlocks(),
) {

    /**
     * The key that answered last in the reader, and the selection it answered under: this session only.
     *
     * Nothing here writes the selection, so a key that stopped answering would be asked first on every page and cost a
     * request each time. This remembers which entry answered, so the pages after it go straight there. It is dropped the
     * moment he picks another key - the recorded selection no longer matches - and it is never stored, so a restart
     * begins again at the key he selected. A batch's page names its entry, so a batch never reads this.
     */
    @Volatile private var readerFailover: Pair<String?, String>? = null

    /**
     * The last pick he made on the screen, as the store counts them, so his own choice is never skipped past.
     *
     * A key he chooses is his newest word: a pick of his own clears the blocks, so a key that refused earlier in the
     * session is asked when he asks for it. A run's own moves do not count as a pick, so they leave the blocks alone.
     * @Volatile because more than one call reads it at a time.
     */
    @Volatile private var pickSeen: Int? = null

    /**
     * Runs [attempt] with a key, walking his order when auto-switch allows it, and answers what the first success did.
     *
     * [prefer] is the entry the caller is working with - a Studio batch's own pick - and it is where the walk starts
     * when the order still holds it. Null, or an entry that has since been deleted, falls back to the selection the app
     * keeps for reading.
     */
    suspend fun <T> withKey(
        engine: EngineId,
        prefer: String? = null,
        attempt: suspend (entry: CustomAiEntry, key: String) -> T,
    ): T {
        val s = settings.current()
        val order = s.customKeys
        // Before the first start has written the list there is one address and one key, as an older version kept them.
        // That is the same state EngineRegistry describes, so the engine calls what the settings screen shows.
        if (order.isEmpty()) {
            val key = keys.get(engine) ?: throw EngineException(EngineFailure.MissingKey(engine))
            return attempt(CustomAiEntry(CustomAiEntry.FIRST_ID, s.customBaseUrl, s.modelFor(engine)), key)
        }
        val selection = s.customKeyInUse()?.id
        // A pick of his own is his newest word, and it is read before the start is chosen: it starts the session's
        // blocks over and drops the reader's memory of which key answered last. Dropping the memory later would leave
        // this very page routed to the key that answered before his press - the thing his pick is meant to overrule.
        val pick = s.customPickStamp
        val seen = pickSeen
        // The first call only records the stamp it starts under: a ring built after his pick already has it, and the
        // blocks it was handed belong to that pick. A pick made after this call is what clears them.
        if (seen == null) pickSeen = pick else if (pick != seen) {
            blocks.clear()
            readerFailover = null
            pickSeen = pick
        }
        // A page that names its entry is answered at that entry and nowhere else; the reader's page starts at the key
        // that answered last, and at the selection when nothing has or when he has picked another key since.
        val remembered = readerFailover?.takeIf { it.first == selection }?.second
        val selectedId = prefer?.takeIf { wanted -> order.any { it.id == wanted } }
            ?: remembered?.takeIf { id -> order.any { it.id == id } }
            ?: selection
        val start = order.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
        // A caller that names an entry is a Studio batch, and inside a batch the ladder owns which model translates: the
        // ring walks nothing there, so a page is asked at the entry the batch is on and a refusal reaches the ladder that
        // decides where to move. Walking here would spend the other keys under the page and hide from the ladder which
        // model answered, and every page would start again at the entry the batch had already left.
        val walks = s.autoSwitchCustomKeys && prefer == null
        val blocked: (Int) -> Boolean = { i -> blocks.isBlocked(order[i].id) }
        // A page does not pay for a key that is already out: it begins at the first key after the one he selected that
        // may be tried. With the walk off his own key is asked whatever was said about it - that is what no switching is.
        val movedOn = walks && blocked(start)
        var at = if (movedOn) KeyWalk.first(order.size, start, blocked) ?: start else start
        // His rule: the first move from the starting key is one step forward, and every move after it steps back one
        // first. A page that had to begin past a blocked key is already one move in, so its first failure steps back.
        var firstMove = !movedOn
        // Every key this call has asked, so a window that expires mid-walk cannot send it round the same keys again: the
        // page is finished with its keys when it has asked each of them once, whatever the clock says.
        val visited = mutableSetOf(at)
        val mayNotTry: (Int) -> Boolean = { i -> i in visited || blocked(i) }

        val troubles = mutableListOf<KeyTrouble>()
        while (true) {
            val entry = order[at]
            val label = CustomAiEntry.label(entry.number)
            val key = keys.getCustom(entry.id)
            if (key == null) {
                val failure = EngineFailure.MissingKey(engine)
                if (!walks) throw EngineException(failure)
                troubles += KeyTrouble(label, failure)
                blocks.refusedForRun(entry.id)
            } else try {
                // The key that answered is this call's, and the selection stays where he put it: the walk is how a page
                // gets finished, not a way to move what he chose. It used to be written here, and a page that failed
                // once quietly changed the key every screen named - the selection is his answer, and a refusal is the
                // engine's. A Studio batch carries the entry it moved to for the rest of its own run (the ladder in
                // StudioTranslator), and the next run starts at his selection again.
                val value = attempt(entry, key)
                // A key that answered is available again, and the reader's next page starts where this one answered.
                // The selection itself is never written.
                blocks.answered(entry.id)
                if (prefer == null) readerFailover = if (entry.id == selection) null else selection to entry.id
                return value
            } catch (e: EngineException) {
                if (!walks || !e.failure.maySwitchKey) throw e
                troubles += KeyTrouble(label, e.failure)
                // What the failure says about this key: a limit has the provider's own window, and a refusal or a spent
                // quota has no answer left in this run.
                if (e.failure is EngineFailure.RateLimited) {
                    blocks.limitedFor(entry.id, (e.failure as EngineFailure.RateLimited).retryAfterMs)
                } else {
                    blocks.refusedForRun(entry.id)
                }
            }
            val next = if (firstMove) KeyWalk.first(order.size, at, mayNotTry) else KeyWalk.after(order.size, at, mayNotTry)
            if (next == null) break
            at = next
            visited += next
            firstMove = false
        }
        throw EngineException(EngineFailure.CustomKeysExhausted(engine, troubles))
    }
}
