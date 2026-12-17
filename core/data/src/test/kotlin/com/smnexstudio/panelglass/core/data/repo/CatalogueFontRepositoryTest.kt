package com.smnexstudio.panelglass.core.data.repo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.MemoryDataStore
import com.smnexstudio.panelglass.core.data.download.SystemDownloads
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.model.CatalogueFontDownload
import com.smnexstudio.panelglass.core.model.CatalogueFontState
import com.smnexstudio.panelglass.core.model.FontRole
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CatalogueFontRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val downloads = SystemDownloads(context)
    private val settings = SettingsRepository(MemoryDataStore())
    private val repo = CatalogueFontRepository(context, downloads, settings)
    private val bytes = ByteArray(64) { it.toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private val font = CatalogueFontDownload("cat:example", "https://example.invalid/Example%255Bwght%255D.ttf", bytes.size.toLong(), sha)
    private val installed = File(File(context.filesDir, CatalogueFontDownload.DIRECTORY), font.relativePath)
    private val staged = downloads.finalFile("font-downloads/${font.relativePath}")!!

    @Test fun aVerifiedTransferIsInstalledOnResumeAndDeleteForgetsIt() = runBlocking<Unit> {
        assertEquals("example/Example%5Bwght%5D.ttf", font.relativePath)
        staged.parentFile!!.mkdirs()
        staged.writeBytes(bytes)
        repo.resume(listOf(font)).join()
        await(CatalogueFontState.Ready)
        assertArrayEquals(bytes, installed.readBytes())
        assertFalse(staged.exists())

        settings.setReaderFont(font.id)
        settings.setFontFor(FontRole.DIALOGUE, font.id)
        settings.toggleFontFavourite(font.id)
        repo.delete(font)
        await(CatalogueFontState.Missing)
        assertFalse(installed.exists())
        assertNull(settings.settings.first().readerFontId)
        assertNull(settings.settings.first().fontDialogue)
        assertEquals(emptyList<String>(), settings.fontFavourites.first())
    }

    /**
     * A family this build's catalogue no longer carries: the row is real (its bytes are on the phone and counted), but
     * there is no pinned download to name its file, so the folder itself is what the delete has to reach. The tap used to
     * resolve the id through the catalogue and quietly do nothing.
     */
    @Test fun aFamilyTheCatalogueDroppedIsStillDeletedByItsId() = runBlocking<Unit> {
        val dropped = "cat:dropped_family"
        val folder = File(File(context.filesDir, CatalogueFontDownload.DIRECTORY), "dropped_family")
        folder.mkdirs()
        File(folder, "Dropped-Regular.ttf").writeBytes(bytes)
        File(folder, "incoming.part").writeBytes(ByteArray(4))
        val left = File(File(downloads.root()!!, "font-downloads"), "dropped_family").apply { mkdirs() }
        File(left, "Dropped-Regular.ttf.part").writeBytes(ByteArray(4))
        settings.setReaderFont(dropped)
        assertTrue("the bytes were not counted before the delete", repo.sizes().any { it.id == dropped })

        assertTrue("the delete answered that it had not happened", repo.removeFamily(dropped))
        assertFalse("the family's folder is still there", folder.exists())
        assertFalse("the staged copy is still there", left.exists())
        assertTrue("the bytes are still counted", repo.sizes().none { it.id == dropped })
        assertNull("a pick still names the deleted family", settings.settings.first().readerFontId)
    }

    /** An id that is not a plain family name must not become a path: this deletes the folder it is handed. */
    @Test fun anIdThatIsNotAFamilyNameDeletesNothing() = runBlocking<Unit> {
        val other = File(File(context.filesDir, CatalogueFontDownload.DIRECTORY), "example").apply { mkdirs() }
        File(other, "Example.ttf").writeBytes(bytes)
        assertFalse(repo.removeFamily("cat:../example"))
        assertFalse(repo.removeFamily("user:abc"))
        assertTrue("another family's folder was deleted", File(other, "Example.ttf").exists())
    }

    @Test fun aWrongSizeIsNeverInstalled() = wrongFile(bytes + byteArrayOf(42))

    @Test fun aWrongHashIsNeverInstalled() = wrongFile(ByteArray(bytes.size))

    private fun wrongFile(wrong: ByteArray) = runBlocking<Unit> {
        staged.parentFile!!.mkdirs()
        staged.writeBytes(wrong)
        repo.resume(listOf(font)).join()
        await(CatalogueFontState.Failed)
        assertFalse(installed.exists())
        assertFalse(staged.exists())
    }

    /**
     * A font's transfer follows "download over Wi-Fi only", the same switch a model and a language pack follow, and the
     * only exception is the row that asks for this one transfer now.
     */
    @Test fun theSwitchDecidesWhetherAFontWaitsForWifi() {
        assertTrue("with the switch on a font does not wait for Wi-Fi", CatalogueFontRepository.wifiOnlyFor(switchOn = true, allowMetered = false))
        assertFalse("the row that starts one now still waited for Wi-Fi", CatalogueFontRepository.wifiOnlyFor(switchOn = true, allowMetered = true))
        assertFalse("with the switch off a font still waited for Wi-Fi", CatalogueFontRepository.wifiOnlyFor(switchOn = false, allowMetered = false))
    }

    /**
     * What the downloader says about a held transfer becomes the row's waiting state, so the picker can say what it waits
     * for instead of showing a button that does nothing. Every other note is progress.
     */
    @Test fun aTransferHeldForWifiIsTheWaitingStateAndAnythingElseIsProgress() {
        assertEquals(
            CatalogueFontState.WaitingForWifi,
            CatalogueFontRepository.stateFor(SystemDownloads.WAITING_FOR_WIFI, bytes = 0, total = font.size),
        )
        assertEquals(
            CatalogueFontState.Downloading(42, font.size),
            CatalogueFontRepository.stateFor(null, bytes = 42, total = font.size),
        )
        assertEquals(
            CatalogueFontState.Downloading(64, font.size),
            CatalogueFontRepository.stateFor(SystemDownloads.CHECKING, bytes = 64, total = font.size),
        )
    }

    private suspend fun await(state: CatalogueFontState) = withTimeout(5_000) {
        repo.state.first { it[font.id] == state }
    }
}
