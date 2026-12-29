package com.smnexstudio.panelglass.core.data.backup

/**
 * The settings a backup carries that do not live in the settings DataStore.
 *
 * Two of them, and both for the same reason: the app language and the hosts the reader may move to by itself are kept in
 * their own preference files by the layers that own them, so the data layer cannot read or write them. This is the seam
 * those layers fill in, and the backup calls it in the same two places the settings map is read and written - merged
 * into the file on the way out, applied last on the way in - so a restore still leaves the phone with the file's
 * settings or with none of them.
 *
 * The keys are the file's own words, not the preference keys: a file from a version that knows a third one is read by
 * that version, and this one ignores what it does not know.
 *
 * [ALLOWED_HOSTS] is a permission and not a setting: it is the list of hosts this phone's reader may move to by itself,
 * and it is carried in a file for information and never applied by a restore. It travels in the file because a backup
 * describes the phone it came from, and it stays behind on the way back for the same reason the folder grants do - the
 * grant is this phone's, and a file cannot make it.
 */
interface ExtraSettings {
    /** What these settings are now, by the file's key. */
    fun read(): Map<String, String>

    /** Writes the ones [values] holds; a key or a value this version cannot use is ignored. */
    suspend fun write(values: Map<String, String>)

    /** A phone with neither setting: what a test or a build without the UI layer gets. */
    object None : ExtraSettings {
        override fun read(): Map<String, String> = emptyMap()
        override suspend fun write(values: Map<String, String>) = Unit
    }

    companion object {
        /** The UI language, one of `AppLocale.tags`. */
        const val APP_LANGUAGE = "appLanguage"

        /** The hosts the reader may navigate to by itself, one per line. */
        const val ALLOWED_HOSTS = "allowedHosts"
    }
}
