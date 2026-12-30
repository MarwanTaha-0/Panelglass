package com.smnexstudio.panelglass.core.model

/**
 * The LiteRT-LM backend for every on-device model. The GPU is ~3× faster but locks ~2.8 GB; on the CPU the weights stay a
 * memory-mapped file the system can reclaim (~0.6 GB pinned). AUTO takes Qwen to the CPU on phones under 6 GB of RAM
 * (docs/MEMORY_USAGE.md) and keeps Gemma on the GPU first. A backend the runtime cannot use falls back to the next one in
 * the automatic order whatever the choice, and a manual choice that had to be given up is reported (see `BackendFallback`).
 */
enum class QwenBackend { AUTO, GPU, CPU }

/**
 * Whether an on-device model runs on the CPU with this choice, which is the only backend the thread count reaches.
 * [autoOnCpu] is what Automatic lands on for that model on that phone: Qwen on a phone below its GPU floor, never Gemma.
 */
fun QwenBackend.runsOnCpu(autoOnCpu: Boolean): Boolean = when (this) {
    QwenBackend.CPU -> true
    QwenBackend.GPU -> false
    QwenBackend.AUTO -> autoOnCpu
}

/**
 * Which of the two engine choices a pick is for. The reader reads pages with [BROWSING]; the Studio translates a batch
 * with [BATCHES]. Every screen that can change an engine says which one it is changing.
 */
enum class EngineTarget { BROWSING, BATCHES }

data class Settings(
    val defaultSourceLang: Lang = Lang.JA,
    val defaultTargetLang: Lang = Lang.EN,
    /**
     * The engine a page he is reading is translated with: the reader's viewport and screen translation, and the pages it
     * prepares ahead. The browsing choice in Settings › Engine, and Google Translate (ML Kit, on-device, no key, no
     * large download) unless the user picks something else.
     */
    val readerEngineId: EngineId = EngineId.GOOGLE,
    /**
     * The engine a Studio batch is translated with: one chapter's run, the batch runner, the run service, and a batch
     * that carries on after the app was killed. The batch choice in Settings › Engine.
     *
     * Its own value on purpose: a paid engine can letter a series while the reader keeps the free on-device one, or the
     * other way round, and neither choice is the other's to overwrite.
     */
    val batchEngineId: EngineId = EngineId.GOOGLE,
    /** User-chosen model ids per provider (e.g. `claude-sonnet-4-5`, `openai/gpt-4o-mini`). Not secrets. */
    val models: Map<EngineId, String> = emptyMap(),
    /** BATCHED (default) sends one call per image; SEQUENTIAL does strict 2-back per region. */
    val contextMode: ContextMode = ContextMode.BATCHED,
    /**
     * How many of the lines before the page a prompt carries, inside [CONTEXT_LINES]: the continuity an engine reads a
     * page against. Two was the fixed number until he asked for the choice; 0 sends no context block at all.
     */
    val contextLines: Int = CONTEXT_LINES_DEFAULT,
    /**
     * Whether a vision engine (Gemini) is sent the page's pictures instead of its text.
     *
     * Off is the default, and it is the cheaper mode: the on-device OCR reads the lettering and the engine is sent the
     * lines, exactly as every other engine is. On, the crops go with the request and the engine reads the lettering
     * itself, one picture per bubble, which costs about 258 tokens a bubble and skips the local OCR.
     *
     * Only an engine that can read a crop uses this ([EngineId.readsCrops]); for the rest it changes nothing.
     */
    val sendImagesToEngine: Boolean = false,
    /**
     * Whether a series' own glossary is built by itself after a finished chapter.
     *
     * On unless he turns it off: the build is what gives a series its names and, with them, the characters' genders. Off
     * stops only the automatic run - the Studio's own build still works - and touches nothing already stored.
     */
    val autoGlossary: Boolean = true,
    /**
     * Whether a chapter's pages are read as slices of one page: the seam pass, the seam-owned region the pages give up,
     * and the seam unit that carries a line cut across the join. Off is exactly the behaviour before the feature, with
     * no scan and no extra reads. One setting, reachable from Settings and from the window a batch starts in.
     */
    val seamsEnabled: Boolean = false,
    val adBlockDefault: Boolean = true,
    /** Hide the boxes a page draws itself; its own switch, and [Site.hideAdBoxes] overrides it site by site. */
    val hideAdBoxesDefault: Boolean = true,
    /**
     * The reader's lettering font, a Studio font id (`cat:…` bundled, `user:…` the user's own, `sys:…` the phone's);
     * null is Auto, the comic font for the target language (`StudioFonts.defaultFor`).
     */
    val readerFontId: String? = null,
    /**
     * The Studio's lettering font per text type (see [RoleFonts]): the speech in a balloon, the narration in a caption
     * box, the drawn word of a sound effect. A Studio font id, or null for Auto, which is the comic font for the target
     * language. Until one is chosen every type is drawn with [readerFontId], so a page is lettered as it always was.
     */
    val fontDialogue: String? = null,
    val fontCaption: String? = null,
    val fontSfx: String? = null,
    /**
     * Sound effects are lettered by default: [SfxMode.REPLACE] draws the translation where the effect was, which is what
     * the app has always done. [SfxMode.SKIP] is the switch that leaves them as drawn.
     *
     * [TranslateConfig.sfxMode] carries the other value on purpose: a request built without a [Settings] leaves effects
     * as drawn. The two defaults disagree, and that is the current behaviour rather than a bug to be tidied away: the
     * pipeline's own default is what a bare request gets, and the reader forces Skip in a private window on top of it.
     */
    val sfxMode: SfxMode = SfxMode.REPLACE,
    // Read by the renderer, but no screen sets it: the stored value is always the default. Kept for the setting it is for.
    /** Free text outside a balloon is erased and redrawn by default; [TranslateConfig.freeTextMode] overlays it instead. */
    val freeTextMode: FreeTextMode = FreeTextMode.ERASE,
    val patchQuality: Int = 100,
    /**
     * How many pixels a page may decode to before it is halved (18 MP, about 72 MB as ARGB). Lower shrinks oversized
     * strips before detection, which costs very small text on very long pages; the app allows 8 to 24.
     */
    val pagePixelBudget: Int = 18_000_000,
    /**
     * How much room the translated-page cache may take, in MB: his own number, set on Settings › Storage. The oldest
     * pages go first, so a smaller cap costs the pages he has not opened in a while and never a failure.
     */
    val pageCacheMb: Int = 75,
    /**
     * How long the Studio's trash keeps a deleted series, chapter or page, in days, before a sweep destroys it.
     *
     * His own number: the trash is the only thing that ever destroys what he deleted, so how long it waits there is his
     * to say, and fifteen days is what the app starts with.
     */
    val trashDays: Int = 15,
    /**
     * What the Studio's trash may hold in all, in MB. Past it the oldest entries go first, so the newest delete is the
     * last thing to leave. A cap at all because the trash shares the phone with everything else, and this number
     * because how much room that is worth is his call.
     */
    val trashCapMb: Int = 1024,
    /**
     * How many pages below the one on screen the reader prepares ahead: 0 to 10, 3 by default, 0 turns it off.
     *
     * It is his own setting rather than a constant because it spends translation calls on pages he has not reached:
     * the point is to meet a finished page instead of a spinner, and the cost is calls he did not ask for page by page.
     */
    val readerPrefetch: Int = 3,
    /**
     * Whether prepare-ahead may run on a metered connection. Wi-Fi only by default: the pages below the one he is reading
     * are translated before he asks for them, and spending his mobile data on pages he may never reach is not a cost he
     * agreed to. It never touches the page on screen, which loads on whatever connection he is on.
     */
    val prefetchWifiOnly: Boolean = true,
    /**
     * One entry per site checked for prepare-ahead: site, engine, zoom and whether it agreed. Empty until a site is
     * checked, which is why a site he has never read never prefetches, and a record made under another engine or zoom
     * is not evidence for this one.
     */
    val prefetchChecks: Set<String> = emptySet(),
    /**
     * Whether a page he opens starts translating by itself, for every site at once (Settings › Reader).
     *
     * Off by default, and his to turn on: a page that starts on its own spends tokens without a tap, so it is a cost he
     * has to ask for. A site's own switch is separate and either one is enough.
     */
    val translateOnOpen: Boolean = false,
    val blockListUpdatedAt: Long = 0L,
    val appTheme: AppTheme = AppTheme.DEFAULT,
    /**
     * The night the private window is drawn in. Separate from [appTheme] on purpose: the private window must not follow
     * the app's identity, but it no longer has to be one fixed night either, so its colour is its own setting.
     */
    val privateWindowTint: PrivateWindowTint = PrivateWindowTint.DEFAULT,
    /**
     * Whether the theme has ever been chosen. False only until the first choice: the first run asks for one of the
     * eight, and any later change comes from Settings, so a fresh install cannot silently keep Default.
     */
    val themeChosen: Boolean = false,
    /** Where Qwen runs; [QwenBackend.AUTO] decides by the phone's RAM. */
    val qwenBackend: QwenBackend = QwenBackend.AUTO,
    /**
     * How many CPU threads an on-device model may use, or null for Automatic, the runtime's own choice. LiteRT-LM takes
     * the count on its CPU backend, which is the backend a model runs on when the GPU is not the one used: Qwen set to
     * the CPU, or a GPU that could not load. A phone that runs hot at the default count can be turned down here.
     */
    val localCpuThreads: Int? = null,
    /** Notes for the AI engines on every series (tone, honorifics); a series adds its own in the reader. */
    val translationNotes: String = TranslationNotes.DEFAULT,
    /** Ask GitHub for a newer release once a day at start (Settings › About); the manual check works either way. */
    val autoUpdateCheck: Boolean = true,
    /** A Studio run on an on-device model waits for the charger (Settings › Models); the reader is not affected. */
    val studioOnlyWhileCharging: Boolean = false,
    /**
     * Seconds a Studio batch waits between two pages (Settings › Studio): a series run back to back is what heats the
     * phone, and a pause he can set is cheaper than one the phone forces. 0 is off, and the default, so an update does
     * not slow a run down for someone who never asked for a breather. A chapter started by hand is never held.
     */
    val studioPageGapSeconds: Int = 0,
    /**
     * How many pages a batch works between two of those pauses (Settings › Studio). 1 is a pause after every page, and
     * the default, so a version that never asked keeps the pacing it had. [studioPageGapSeconds] is how long the pause
     * is; this is how often it comes, and a value below 1 reads as 1.
     */
    val studioPageGapPages: Int = 1,
    /**
     * Whether the app limits how many engine calls it starts per minute (Settings › Studio, beside the batch's own
     * pacing). Off by default: he turns it on when a provider's rate limit is in the way, and off again when he wants the
     * speed back. On, a call waits only when that minute's budget is already spent; the rest are not delayed at all.
     */
    val rateLimitPerMinuteOn: Boolean = false,
    /**
     * How many engine calls may start in a minute while that limit is on. 30 sits under a 40-a-minute ceiling, which is
     * what a batch held for minutes looks like to a provider.
     */
    val rateLimitPerMinute: Int = 30,
    /**
     * Whether a Studio run stands aside while the phone is too hot or the battery is low, and carries on by itself when
     * that clears (Settings › Studio). On by default: a run that keeps working through a severe thermal state is how a
     * phone gets throttled mid-series. Off is a choice he can make, and then only the pauses he started himself stop it.
     */
    val studioAutoPause: Boolean = true,
    /**
     * Where a Studio manga with no folder of its own is exported (Settings › Studio): a persisted SAF tree URI, or
     * null for `Download/Panelglass`.
     */
    val studioExportFolder: String? = null,
    /**
     * The folder the user picked as their Mihon library (a persisted tree URI, read-only), remembered so a second
     * visit needs no picker; null until the first pick.
     */
    val mihonTreeUri: String? = null,
    /**
     * Where a batch writes a finished chapter (a persisted tree URI with read and write access), normally the same
     * Mihon library folder as [mihonTreeUri]. It is a second value rather than that one because scanning only ever
     * reads, so [mihonTreeUri] is adopted read-only; a batch that means to write asks for the write grant separately
     * and can be refused, where a read-only folder is simply a folder a batch does not save into.
     */
    val studioSaveTreeUri: String? = null,
    /**
     * Whether a finished chapter is written as a folder of images or as one archive. [SaveFormat.CBZ] is the default:
     * a chapter that leaves the app is one file the library, a sync or a share can carry whole, and the folder shape is
     * still there for anyone who wants to look inside one (Settings › Studio). The Studio's own export has its own
     * format picker and is not this setting.
     */
    val studioSaveFormat: SaveFormat = SaveFormat.CBZ,
    /** Models and language packs download over Wi-Fi only (Settings › Models & downloads); off allows mobile data too. */
    val downloadWifiOnly: Boolean = true,
    /**
     * Server address for Custom AI; not a secret. Read only while [customKeys] is empty: it is what the single Custom AI
     * of an older version left behind, and the engine falls back to it until the first start writes the entry.
     */
    val customBaseUrl: String = "",
    /**
     * His own OpenAI-compatible servers, in the order he arranged them. The order is his and never reorders itself; what
     * the app translates with is [customSelectedId].
     */
    val customKeys: List<CustomAiEntry> = emptyList(),
    /**
     * Which of [customKeys] the app translates with, in the reader and in a Studio batch alike: one key, chosen once.
     *
     * Marwan's call, after the screen showed a tick on one key and an engine row naming another: a key he picks is the
     * key every Custom AI path uses, whether the engine he set for browsing is Custom AI or the batches one is. Null, or
     * an entry that has since gone, means the head of his order.
     */
    val customSelectedId: String? = null,
    /**
     * How many times he has picked a key himself, as the store counts them.
     *
     * A pick of his own is his newest word: the walk reads this to give every key its chance again, so a key that
     * refused earlier is asked when he asks for it. A run's own moves do not count.
     */
    val customPickStamp: Int = 0,
    /** Whether a key that fails hands over to the next one in his order. Off: he picks the key and a failure changes nothing. */
    val autoSwitchCustomKeys: Boolean = false,
    /**
     * The last model list each of his entries answered with, by entry id: the sheet opens on what it knows and asks the
     * server again only when he taps Refresh. A cache, never a source of truth.
     */
    val customModels: Map<String, List<String>> = emptyMap(),
    /**
     * What each entry's own model list said about thinking, per model id, as the provider documented it: "off",
     * "reduce:<effort>" or "default". Written only by the explicit model-list refresh, and empty whenever the provider
     * said nothing this app understood - which is the ordinary case, and leaves every rule exactly as it was.
     */
    val customThinkingCaps: Map<String, Map<String, String>> = emptyMap(),
    /** When [customThinkingCaps] was written for an entry: the facts expire rather than being trusted for ever. */
    val customThinkingCapsAt: Map<String, Long> = emptyMap(),
    /**
     * What one entry learned about one model's thinking control, keyed `"<entry id>|<model id>"`: the field that worked
     * (the field and its value, as the engine stores it), or [CustomAiEntry.THINKING_REFUSED] when the model refused
     * the route's own field.
     *
     * Per model rather than per entry because one entry holds several models, and a control that stops one is a 400 on
     * the next: the answer a probe found for one model is not evidence about another.
     */
    val customThinkingProfiles: Map<String, String> = emptyMap(),
    /**
     * The addressing segment each route puts in front of its model ids, learned from that route's own list, keyed by
     * the normalised server address. A route that has taught nothing has no entry here, and its ids are stored and sent
     * exactly as they were typed. See [RoutePrefix].
     */
    val customRoutePrefixes: Map<String, String> = emptyMap(),
) {
    /** The Custom AI entry the app translates with - the reader's pages and a Studio batch alike: the selected one. */
    fun customKeyInUse(): CustomAiEntry? =
        customSelectedId?.let { id -> customKeys.firstOrNull { it.id == id } } ?: customKeys.firstOrNull()

    /** Where [id] sits in his order, 0-based; -1 when it is not in it. */
    fun customKeyIndex(id: String): Int = customKeys.indexOfFirst { it.id == id }

    /**
     * The entry that takes over when [id] is deleted: the next one in his order, or the one before it when it was the
     * last. Null when nothing is left. One rule, so the delete's confirmation and the delete itself cannot disagree.
     */
    fun customSuccessor(id: String): CustomAiEntry? {
        val index = customKeyIndex(id)
        if (index < 0) return null
        val rest = customKeys.filterNot { it.id == id }
        return rest.getOrNull(index) ?: rest.lastOrNull()
    }

    /**
     * The model to call for [id]: the user's choice, else the provider's default; blank when neither exists. A
     * stored id the provider has since retired (an old default a user saved as-is) resolves to the current default
     * rather than to a 404.
     */
    fun modelFor(id: EngineId): String {
        val stored = models[id]?.trim()?.takeIf { it.isNotEmpty() }
        // The retired list is Gemini's own: another server may serve a model of that name itself, and reading its
        // choice as retired replaced it with an empty default, which reads as "no model configured".
        val retired = id == EngineId.GEMINI && stored in RETIRED_MODELS
        return if (stored == null || retired) id.defaultModel.orEmpty() else stored
    }

    companion object {
        /** Former defaults the providers now refuse ("no longer available to new users"). */
        val RETIRED_MODELS = setOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-2.0-flash-lite")

        /**
         * The lines before a page a prompt carries unless he says otherwise, and the range Settings › Languages & notes
         * offers. Five is the number he asked for; two was the fixed one before it was his to set.
         */
        const val CONTEXT_LINES_DEFAULT = 5
        val CONTEXT_LINES = 0..10
    }

    /**
     * Resolves a saved site's own languages onto the global defaults.
     *
     * The engine is not a site's to choose: a page he is reading translates with [readerEngineId] whatever site it is
     * on. [Site.engineId] is kept and deliberately not read here - the owner's call of 2026-12-11 - and that comment is
     * where the reason lives.
     */
    fun resolve(site: Site?): TranslateConfig = TranslateConfig(
        src = site?.sourceLang ?: defaultSourceLang,
        tgt = site?.targetLang ?: defaultTargetLang,
        engineId = readerEngineId,
        sfxMode = sfxMode,
        freeTextMode = freeTextMode,
        fontId = readerFontId,
        patchQuality = patchQuality,
        pagePixelBudget = pagePixelBudget,
        contextMode = contextMode,
        contextLines = contextLines,
        notes = translationNotes,
        imageInput = sendImagesToEngine,
    )
}

/**
 * The thread counts Settings › Models offers for the on-device models, given the phone's cores. Automatic comes first and
 * is null: the runtime's own choice, which is what every phone had before the setting existed. The counts above it are
 * the ones worth choosing — one thread is not a choice anyone wants — and none beyond what the phone can run.
 */
object CpuThreads {
    /** Automatic, then every count the app offers, given how many cores the phone has. */
    fun offered(cores: Int): List<Int?> = listOf(null) + OFFERED.filter { it <= cores }

    /** A stored count, or null for Automatic: a value the runtime cannot take reads as Automatic, never as a crash. */
    fun stored(value: Int?): Int? = value?.takeIf { it in 1..MAX }

    /** The counts offered above Automatic; a phone with fewer cores is offered only the ones it has. */
    val OFFERED = listOf(2, 3, 4, 6, 8)

    /** The most threads the setting will carry, whatever a stored value says. */
    const val MAX = 16
}
