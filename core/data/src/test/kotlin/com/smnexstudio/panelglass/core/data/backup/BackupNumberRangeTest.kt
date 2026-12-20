package com.smnexstudio.panelglass.core.data.backup

import com.smnexstudio.panelglass.core.data.MemoryDataStore
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.model.CpuThreads
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Numbers a backup carries, which the restore promises to bring into the range their own setting allows.
 *
 * The promise was in the doc and only four settings kept it; the rest were written as they came out of the file, so a
 * backup from a version with a wider range, or a hand-edited one, left a value no screen could have set. The check is on
 * the stored value itself (through a second backup), not on what a reader clamps it to, because a value stored out of
 * range is still what the next export carries and what any other reader of that key sees.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupNumberRangeTest {
    private fun settings() = SettingsRepository(MemoryDataStore())

    private fun stored(values: Map<String, String>) = runBlocking {
        val s = settings()
        s.restoreSettings(values)
        s.backupSettings()
    }

    @Test fun aQualityAboveItsRangeComesBackAtTheTopOfIt() {
        assertEquals("100", stored(mapOf("patchQuality" to "500"))["patchQuality"])
    }

    @Test fun aNegativeQualityComesBackAtTheBottomOfItsRange() {
        assertEquals("0", stored(mapOf("patchQuality" to "-5"))["patchQuality"])
    }

    @Test fun aPageGapPagesAboveItsRangeComesBackAtTheTopOfIt() {
        assertEquals("500", stored(mapOf("studioPageGapPages" to "99999"))["studioPageGapPages"])
    }

    @Test fun aRateLimitBelowItsRangeComesBackAtTheBottomOfIt() {
        assertEquals("5", stored(mapOf("rateLimitPerMinute" to "0"))["rateLimitPerMinute"])
    }

    @Test fun aPagePixelBudgetAboveItsRangeComesBackAtTheTopOfIt() {
        assertEquals("24000000", stored(mapOf("pagePixelBudget" to "999999999"))["pagePixelBudget"])
    }

    @Test fun aThreadCountTheAppDoesNotOfferComesBackAsAutomatic() {
        val after = stored(mapOf("localCpuThreads" to "99"))
        assertNull("an impossible count is Automatic, not a count", after["localCpuThreads"])
        assertFalse(after.containsKey("localCpuThreads"))
    }

    @Test fun aThreadCountInsideTheRangeIsKept() {
        assertEquals(CpuThreads.MAX.toString(), stored(mapOf("localCpuThreads" to CpuThreads.MAX.toString()))["localCpuThreads"])
    }

    @Test fun everyNumberInTheBackupHasARange() {
        val missing = (SettingsRepository.BACKUP_INTS + SettingsRepository.BACKUP_CLAMPED)
            .map { it.name }
            .filterNot { SettingsRepository.INT_RANGES.keys.any { key -> key.name == it } }
        assertEquals("every restored number has a range its setter applies", emptyList<String>(), missing)
    }
}
