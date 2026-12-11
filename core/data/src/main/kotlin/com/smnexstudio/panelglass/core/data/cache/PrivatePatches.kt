package com.smnexstudio.panelglass.core.data.cache

import javax.inject.Qualifier

/**
 * The patch store that belongs to the private window: its own directory, so the whole of it can be deleted in one go
 * and nothing in it can ever be mistaken for a normal entry.
 *
 * A private window still reads the normal cache, because a page cached in an ordinary window leaks nothing back into
 * the private one. What it writes goes here, because a cache file is the translated page itself, and a page shown in a
 * private window must not outlive the window.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PrivatePatches
