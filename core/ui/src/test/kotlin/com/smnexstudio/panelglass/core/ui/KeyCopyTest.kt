package com.smnexstudio.panelglass.core.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * What the copy button beside the key field copies.
 *
 * The field is masked and the button is the only way the key leaves the entry: what he typed is what he means, so it
 * wins over the saved one, and the saved one is copied only while the field is empty. Nothing to copy is nothing.
 */
class KeyCopyTest {
    @Test
    fun aTypedKeyIsWhatGetsCopied() {
        assertEquals("sk-typed", keyToCopy("sk-typed", "sk-saved"))
    }

    @Test
    fun anEmptyFieldCopiesTheSavedKey() {
        assertEquals("sk-saved", keyToCopy("", "sk-saved"))
        assertEquals("sk-saved", keyToCopy("   ", "sk-saved"))
    }

    @Test
    fun nothingToCopyIsNothing() {
        assertNull(keyToCopy("", null))
        assertNull(keyToCopy("   ", "  "))
        assertNull(keyToCopy("", ""))
    }
}
