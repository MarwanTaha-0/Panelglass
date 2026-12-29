package com.smnexstudio.panelglass.feature.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Where a saved entry's thinking probe runs.
 *
 * The probe asks a route a few small questions and writes the answer where the next page reads it. That is not the
 * screen's work: the sheet closes as soon as Save returns, and a probe tied to its view model was cancelled with it and
 * wrote nothing, so the page paid for the whole ladder on its first translation. This scope is the app's - one per
 * process, outliving every screen - and one probe failing cannot take another with it.
 */
internal object ThinkingProbes {
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
