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

    private suspend fun await(state: CatalogueFontState) = withTimeout(5_000) {
        repo.state.first { it[font.id] == state }
    }
}
