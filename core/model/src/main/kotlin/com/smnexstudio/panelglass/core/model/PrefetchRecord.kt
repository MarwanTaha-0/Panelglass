package com.smnexstudio.panelglass.core.model

/**
 * Where a site's prepare-ahead verdicts live for the window that is reading.
 *
 * There are two modes, the same two the translation cache has. A normal window writes the record to the app's store, so
 * a site checked once stays checked. A private window must leave nothing behind, so it gets a record that only exists
 * in memory for that session and is dropped when the window closes; the check then runs again next time, which costs
 * one extra translation call per site per session.
 *
 * The split is by object, not by flag: the private implementation has no way to reach the store, so a private window
 * cannot write a verdict even by mistake.
 */
interface PrefetchRecord {
    /** What the app knows about [host] on [engineId] at [scale] right now. */
    fun verdict(host: String, engineId: String, scale: Float): PrefetchVerdict

    /** Records the result of a check made in this window. */
    suspend fun record(host: String, engineId: String, scale: Float, agrees: Boolean)
}

/**
 * A record that lives only as long as this object does, for a private window: nothing it is told can reach the store.
 */
class MemoryPrefetchRecord(initial: Set<String> = emptySet()) : PrefetchRecord {
    private val entries = initial.toMutableSet()

    override fun verdict(host: String, engineId: String, scale: Float): PrefetchVerdict =
        prefetchVerdict(entries.toSet(), host, engineId, scale)

    override suspend fun record(host: String, engineId: String, scale: Float, agrees: Boolean) {
        if (host.isBlank()) return
        val stale = "$host|$engineId|${prefetchScaleKey(scale)}|"
        entries.removeAll { it.startsWith(stale) }
        entries += prefetchEntry(host, engineId, scale, agrees)
    }
}

/**
 * A record backed by the app's store, for a normal window. It reads through [checks] and writes through [save], so this
 * class holds no store of its own and cannot be handed to a private window by accident.
 */
class StoredPrefetchRecord(
    private val checks: () -> Set<String>,
    private val save: suspend (host: String, engineId: String, scale: Float, agrees: Boolean) -> Unit,
) : PrefetchRecord {
    override fun verdict(host: String, engineId: String, scale: Float): PrefetchVerdict =
        prefetchVerdict(checks(), host, engineId, scale)

    override suspend fun record(host: String, engineId: String, scale: Float, agrees: Boolean) {
        if (host.isBlank()) return
        save(host, engineId, scale, agrees)
    }
}
