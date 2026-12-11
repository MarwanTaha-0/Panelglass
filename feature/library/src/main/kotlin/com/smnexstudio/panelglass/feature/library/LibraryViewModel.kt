package com.smnexstudio.panelglass.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.HistoryRepository
import com.smnexstudio.panelglass.core.data.repo.SiteRepository
import com.smnexstudio.panelglass.core.model.HistoryEntry
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.model.Site
import com.smnexstudio.panelglass.core.model.WebUrl
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val sites: SiteRepository,
    private val settingsRepo: SettingsRepository,
    private val history: HistoryRepository,
) : ViewModel() {
    val siteList: StateFlow<List<Site>> = sites.sites.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val settings: StateFlow<Settings> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())
    val recent: StateFlow<List<HistoryEntry>> = history.recent.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Whether each list has been read at least once. Both lists start empty, which is also what an empty library looks
     * like, so the screens need this to tell "nothing here" from "not read yet".
     *
     * The flag is set by the read itself, not by the list changing. A state flow hands out its placeholder the moment it
     * is subscribed to, so "the list emitted" and "the list has arrived" are two different events: derived from the list,
     * both screens were told their list was read before the database had answered, the placeholders never drew, and
     * "no sites yet" flashed over a library that was on its way. Once set it stays set, so a screen coming back to a tab
     * draws the list it already has instead of placeholders over it.
     */
    private val sitesRead = MutableStateFlow(false)
    private val historyRead = MutableStateFlow(false)

    val loadingSites: StateFlow<Boolean> = sitesRead.map { !it }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** The same for [recent]. */
    val loadingHistory: StateFlow<Boolean> = historyRead.map { !it }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    init {
        // One read each, over as soon as the first list lands: what the screens are waiting for is the database's
        // answer, not the placeholder the state flow above starts with.
        viewModelScope.launch { sites.sites.first(); sitesRead.value = true }
        viewModelScope.launch { history.recent.first(); historyRead.value = true }
    }

    fun add(name: String, url: String, sourceLang: Lang? = null, targetLang: Lang? = null) = viewModelScope.launch {
        // https only: an http address is saved as its https upgrade.
        val normalised = WebUrl.https(url) ?: return@launch
        val display = name.trim().ifEmpty { Site.hostOf(normalised).substringBefore('.').replaceFirstChar { it.uppercase() } }
        // Read, not taken from [settings]'s placeholder: this answer is written into the database with the site, so a
        // site added in the first moments after the app opens would keep a default that was never the user's.
        sites.add(
            Site(
                name = display, url = normalised, sourceLang = sourceLang, targetLang = targetLang,
                adBlockEnabled = settingsRepo.current().adBlockDefault,
            ),
        )
    }

    /**
     * Saves the pair picked before opening [site], then [then] (navigation) once the reader can read it back. A choice
     * equal to the Settings default is stored as "no override", so the site keeps following later Settings changes.
     */
    fun openWith(site: Site, src: Lang, tgt: Lang, then: () -> Unit) = viewModelScope.launch {
        // Read, not taken from [settings]'s placeholder: this decides whether the site keeps an override, and an
        // override is written into the database. Compared against a default that is not the user's, a pair equal to his
        // real default would be frozen onto the site - which is the one thing "no override" exists to prevent.
        val s = settingsRepo.current()
        val updated = site.copy(
            sourceLang = src.takeIf { it != s.defaultSourceLang },
            targetLang = tgt.takeIf { it != s.defaultTargetLang },
        )
        if (updated != site) sites.update(updated)
        then()
    }

    fun update(site: Site) = viewModelScope.launch { sites.update(site) }
    fun delete(site: Site) = viewModelScope.launch { sites.delete(site) }
    fun togglePin(site: Site) = viewModelScope.launch { sites.setPinned(site, !site.pinned) }
    fun deleteHistory(entry: HistoryEntry) = viewModelScope.launch { history.delete(entry) }
    fun clearHistory() = viewModelScope.launch { history.clear() }
}
