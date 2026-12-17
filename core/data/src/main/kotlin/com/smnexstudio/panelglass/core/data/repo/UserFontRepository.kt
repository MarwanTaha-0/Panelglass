package com.smnexstudio.panelglass.core.data.repo

import android.content.Context
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.model.UserFont
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** The fonts the user added (docs/STUDIO_PLAN.md › My fonts): rows only; the files are the importer's. */
@Singleton
class UserFontRepository @Inject constructor(
    db: PanelglassDb,
    private val settings: SettingsRepository,
    @ApplicationContext context: Context,
) {
    private val dao = db.userFonts()

    /** Where the importer keeps the files; the rows name them, so the two are read together. */
    val dir = File(context.filesDir, "fonts/user")

    /** The bytes one font's files take: its regular face and any bold, italic or bold-italic beside it. */
    fun bytes(font: UserFont): Long = font.files.values.sumOf { File(dir, it).length() }

    /** Every byte the user's fonts take, including a copy no row names yet (a pick killed before its row was saved). */
    fun bytes(): Long = dir.listFiles().orEmpty().filter { it.isFile }.sumOf { it.length() }

    val fonts: Flow<List<UserFont>> = dao.observeAll()
    suspend fun all(): List<UserFont> = dao.all()
    suspend fun save(font: UserFont) = dao.upsert(font)
    /**
     * Drops the font, its files and every setting that still names it, so no screen asks the reader for a font that is
     * gone and no bytes stay behind that only a sweep at the next start would find.
     */
    suspend fun delete(font: UserFont) {
        dao.delete(font)
        settings.forgetFont(font.id)
        font.files.values.forEach { File(dir, it).delete() }
    }

    /** How many bubbles use [id] (they fall back to the language default once it is deleted). */
    suspend fun usage(id: String): Int = dao.bubblesUsing("\"$id\"")
}
