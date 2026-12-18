package com.smnexstudio.panelglass.core.model

/**
 * The addressing prefix some providers put in front of every model id in their list ("models/gemini-3.6-flash").
 *
 * It is the server's addressing, not part of the name, and the decision to show it or not is made once per list and
 * never per id: a list where every id carries it is shown without it, and a list where even one does not is shown exactly
 * as it came. An id's interior is never edited, and what is shown is what a request sends.
 */
const val MODELS_PREFIX = "models/"

/** Whether every id in a list the server returned carries [MODELS_PREFIX]. Empty lists are not prefixed. */
fun listIsPrefixed(ids: List<String>): Boolean = ids.isNotEmpty() && ids.all { it.startsWith(MODELS_PREFIX) }

/** The id as the list is shown: bare only when the whole list carried the prefix, untouched otherwise. */
fun shownModelId(id: String, listPrefixed: Boolean): String = if (listPrefixed) id.removePrefix(MODELS_PREFIX) else id
