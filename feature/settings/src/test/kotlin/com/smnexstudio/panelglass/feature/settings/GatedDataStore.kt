package com.smnexstudio.panelglass.feature.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.toMutablePreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

/**
 * A settings store that answers nothing until the test opens it: a cold start, where the settings are read from disk a
 * frame or two after the first screen is drawn. Every other store [SettingsRig] builds answers at once, so a screen that
 * drew a default before the read could not be seen at all.
 */
internal class GatedDataStore : DataStore<Preferences> {
    private val state = MutableStateFlow<Preferences?>(null)

    /** Answers from now on, with [values] written over the store's own empty state. */
    fun open(values: Map<String, String> = emptyMap()) {
        val prefs = emptyPreferences().toMutablePreferences()
        for ((key, value) in values) prefs[stringPreferencesKey(key)] = value
        state.value = prefs
    }

    override val data: Flow<Preferences> = state.filterNotNull()

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        val next = transform(state.value ?: emptyPreferences())
        state.value = next
        return next
    }
}
