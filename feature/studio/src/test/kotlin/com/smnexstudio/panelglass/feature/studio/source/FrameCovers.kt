package com.smnexstudio.panelglass.feature.studio.source

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * The documents provider behind the picked covers on a frame.
 *
 * The cover screen reads a picked cover through the content resolver and decodes it, so a made-up `content://` URI is
 * not a cover at all: the decode fails on a worker thread, the grid draws empty placeholders, and the failure outlives
 * the test that made it, turning whichever test runs next red. Serving real pictures keeps the frame a picture of the
 * screen the user sees, and keeps the decode off the error path.
 */
class FrameCovers : ContentProvider() {

    companion object {
        const val AUTHORITY = "mihon"

        private val pictures = HashMap<String, File>()

        /** Serves [name] as a real [w] × [h] picture of one colour, and returns the URI that reads it. */
        fun serve(context: Context, name: String, color: Int, w: Int = 300, h: Int = 450): Uri {
            val dir = File(context.cacheDir, "frame-covers").apply { mkdirs() }
            val file = File(dir, name)
            if (!file.isFile) {
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                try {
                    file.outputStream().buffered().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally {
                    bmp.recycle()
                }
            }
            pictures[name] = file
            return Uri.parse("content://$AUTHORITY/$name")
        }
    }

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = pictures[uri.lastPathSegment] ?: throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/png"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        args: Array<out String>?,
        sort: String?,
    ): Cursor {
        val name = uri.lastPathSegment!!
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(cols).apply {
            addRow(cols.map { if (it == OpenableColumns.DISPLAY_NAME) name else if (it == OpenableColumns.SIZE) pictures[name]?.length() else null })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
