package com.smnexstudio.panelglass.core.model

/**
 * One model as the sheet lists it: the id that is called, the name that is shown, and whether the server itself says it
 * can answer a chat request. [canChat] is null when the provider's response carries no such fact, and then the app falls
 * back to what the id's own shape says. The list is never shortened: a model that cannot chat is marked, not dropped.
 */
data class ModelChoice(val id: String, val name: String, val canChat: Boolean? = null)
