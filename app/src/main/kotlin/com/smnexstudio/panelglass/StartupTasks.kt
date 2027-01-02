package com.smnexstudio.panelglass

import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.secure.SecureKeyStore
import com.smnexstudio.panelglass.core.model.CustomAiEntry
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.RunLog

/**
 * What [PanelglassApp] settles at every start, apart from the Application so it is unit-tested:
 *
 * - Someone who installed before Google Translate became the default and never picked an engine was on Qwen: when
 *   the Qwen model is on the phone, that choice is written down so the new default does not switch them.
 * - The one engine that served the whole app is split into the browsing choice and the batch choice once, both seeded
 *   from what was chosen before, so an update changes nothing until he picks one of them.
 * - Google Translate's Japanese, Korean and Chinese packs are fetched until they are all there once; after that a pack
 *   the user deletes is not fetched again. Offline, the fetch fails and the next start tries again.
 * - None of the downloads below starts before the first-open setup is answered: the user sees what is missing, its
 *   size, and picks Wi-Fi only or mobile data too ([SettingsRepository.firstDownloadsChosen]).
 * - manga-ocr (Japanese reading) and LaMa (the Studio's cleanup, on phones with the memory for it) are queued with
 *   DownloadManager until both are queued or on the phone once; the system finishes them across restarts. A model the
 *   user deletes afterwards is not fetched again.
 */
internal class StartupTasks(
    private val settings: SettingsRepository,
    private val keys: SecureKeyStore,
    private val qwenOnPhone: suspend () -> Boolean,
    private val fetchAutomaticPacks: suspend () -> Boolean,
    private val fetchAutomaticModels: suspend () -> Boolean,
) {
    suspend fun run() {
        // Before anything reads the store: what renamed and removed features left behind is not read by this version,
        // and it is removed once so the store stops carrying every site and model the app has ever seen.
        settings.purgeDeadKeys()
        if (!settings.hasEngineChoice() && qwenOnPhone()) settings.setBothEngines(EngineId.QWEN15_LOCAL)
        // After the choice above, which writes what the split is seeded from: both of the two read it from then on.
        settings.splitEngineChoice()
        // The one Custom AI of an older version becomes his first entry, and the key saved for it moves to that entry's
        // own blob. Both steps are safe to run twice: the entry is written once behind a flag in the same edit, and the
        // key is moved only while it is still under the old name.
        if (settings.needsCustomKeyMigration()) {
            settings.migrateCustomKeysOnce()
            keys.adoptLegacyCustomKey(CustomAiEntry.FIRST_ID)
        }
        // After the list exists: the key he picked for batches, when there is one, becomes the one key this version
        // translates with. Behind its own flag, so a start that dies halfway runs it again and nothing is written twice.
        settings.migrateCustomSelectionOnce()
        // The batch choice is reconciled once, and only when it was never written: the batch engine falls back to Google
        // when nothing says otherwise, so an install that shows Custom AI as its engine could run a batch on Google with
        // nothing in the app saying so - and nothing brings it back on an update. A key he wrote himself is his own
        // choice and is left alone.
        if (!settings.batchEngineWasChosen()) {
            val now = settings.current()
            if (now.readerEngineId == EngineId.CUSTOM && now.customSelectedId != null) {
                settings.setBatchEngine(EngineId.CUSTOM)
                RunLog.add("engine: the batch choice was never set and the reader is Custom AI, so the batch is too")
            }
        }
        // Nothing is fetched before the first-open setup is answered (what, how big, which network: MainActivity).
        if (!settings.firstDownloadsChosen()) return
        // The models first: queuing returns at once, while the pack fetch waits for the packs to finish.
        if (!settings.automaticModelsDone() && fetchAutomaticModels()) settings.setAutomaticModelsDone()
        if (!settings.automaticPacksDone() && fetchAutomaticPacks()) settings.setAutomaticPacksDone()
    }
}
