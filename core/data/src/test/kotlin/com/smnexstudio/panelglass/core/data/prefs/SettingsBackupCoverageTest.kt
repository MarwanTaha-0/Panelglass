package com.smnexstudio.panelglass.core.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every setting the app stores is either carried by a backup or written down as left out, with the reason it is.
 *
 * The backup's own lists say what a file holds; [SettingsRepository.LEFT_OUT_SETTINGS] and
 * [SettingsRepository.LEFT_OUT_PREFIXES] say what it does not. A setting added to the key object is in neither until
 * someone decides, and these tests are what turns that silence into a failure: the key object registers every key it
 * makes, so [SettingsRepository.everySettingName] is the app's real list rather than a second list to keep in step.
 *
 * The one thing this cannot see is a key written straight into the store without going through the key object's
 * registration; there is no such key today, and the comment on that registration says why there must not be.
 */
class SettingsBackupCoverageTest {

    private val carried = SettingsRepository.carriedSettingNames()
    private val left = SettingsRepository.LEFT_OUT_SETTINGS
    private val prefixes = SettingsRepository.LEFT_OUT_PREFIXES
    private val every = SettingsRepository.everySettingName()

    @Test fun everySettingIsEitherBackedUpOrWrittenDownAsLeftOut() {
        val unexplained = every.filter { name ->
            name !in carried && name !in left && prefixes.keys.none { name.startsWith(it) }
        }
        assertTrue("these settings are in no backup and in no exclusion list: $unexplained", unexplained.isEmpty())
    }

    @Test fun noSettingIsBothCarriedAndLeftOut() {
        val both = carried intersect left.keys
        assertTrue("carried and left out at once: $both", both.isEmpty())
        val bothPrefix = carried.filter { name -> prefixes.keys.any { name.startsWith(it) } }
        assertTrue("carried and left out by prefix at once: $bothPrefix", bothPrefix.isEmpty())
    }

    @Test fun everyExclusionSaysWhy() {
        val silent = (left + prefixes).filterValues { it.isBlank() }
        assertTrue("left out with no reason: ${silent.keys}", silent.isEmpty())
    }

    @Test fun everyExclusionNamesASettingTheAppHas() {
        val phantom = left.keys - every
        assertTrue("left out but never stored: $phantom", phantom.isEmpty())
        // A prefix is a family made at call time, so no registered name can start with one: that is what it means for the
        // keys it covers to be absent from the registry.
        val registeredUnderAPrefix = every.filter { name -> prefixes.keys.any { name.startsWith(it) } }
        assertTrue("registered under a prefix, so it is not a call-time family: $registeredUnderAPrefix", registeredUnderAPrefix.isEmpty())
    }

    /**
     * The registry is the settings object's own, so a broken or empty one cannot make the tests above pass by having
     * nothing to check. These are the keys a phone always has something stored under, and the names the backup lists use
     * have to be names it holds.
     */
    @Test fun theRegistryIsTheSettingsObjectItself() {
        assertTrue("the registry holds only $every", every.size >= 55)
        assertTrue(
            "the registry is missing keys the app reads",
            every.containsAll(setOf("defaultSourceLang", "readerFont", "studioAutoPause", "translationNotes")),
        )
        assertEquals("carried names that are not stored", emptySet<String>(), carried - every)
    }
}
