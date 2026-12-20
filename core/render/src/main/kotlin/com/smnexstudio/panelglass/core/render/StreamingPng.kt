package com.smnexstudio.panelglass.core.render

import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * A PNG written a few rows at a time.
 *
 * The lossless side of the same problem [StreamingJpeg] answers: a page larger than the pixel budget has to be written
 * at the page's own size, and the platform encoder wants the whole image in memory. Rows go in, deflated rows come out,
 * and nothing else is held.
 *
 * RGBA, eight bits a channel, no interlacing, filter 0 on every row: the plainest legal stream, which every decoder
 * reads and which needs no per-row decision to be made twice.
 */
class StreamingPng(
    private val out: OutputStream,
    private val width: Int,
    private val height: Int,
) {
    private val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, false)
    private val chunk = ByteArray(64 * 1024)
    private val row = ByteArray(1 + width * 4)
    private var started = false
    private val crc = CRC32()

    fun writeRows(argb: IntArray, rowCount: Int) {
        if (!started) { writeHeader(); started = true }
        for (r in 0 until rowCount) {
            row[0] = 0
            var i = 1
            val base = r * width
            for (x in 0 until width) {
                val p = argb[base + x]
                row[i] = (p shr 16).toByte()
                row[i + 1] = (p shr 8).toByte()
                row[i + 2] = p.toByte()
                row[i + 3] = (p ushr 24).toByte()
                i += 4
            }
            deflater.setInput(row)
            while (!deflater.needsInput()) drain(Deflater.NO_FLUSH)
        }
    }

    fun finish() {
        if (!started) { writeHeader(); started = true }
        deflater.finish()
        while (!deflater.finished()) {
            val n = deflater.deflate(chunk)
            if (n <= 0) break
            writeIdat(n)
        }
        writeChunk("IEND", ByteArray(0))
        out.flush()
        deflater.end()
    }

    private fun drain(flush: Int) {
        while (true) {
            val n = deflater.deflate(chunk, 0, chunk.size, flush)
            if (n <= 0) return
            writeIdat(n)
        }
    }

    private fun writeHeader() {
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        val ihdr = ByteArray(13)
        putInt(ihdr, 0, width)
        putInt(ihdr, 4, height)
        ihdr[8] = 8 // bits a channel
        ihdr[9] = 6 // RGBA
        ihdr[10] = 0; ihdr[11] = 0; ihdr[12] = 0
        writeChunk("IHDR", ihdr)
    }

    private fun writeIdat(n: Int) {
        val data = ByteArray(n)
        System.arraycopy(chunk, 0, data, 0, n)
        writeChunk("IDAT", data)
    }

    private fun writeChunk(type: String, data: ByteArray) {
        val length = ByteArray(4).also { putInt(it, 0, data.size) }
        out.write(length)
        val name = type.toByteArray(Charsets.US_ASCII)
        out.write(name)
        out.write(data)
        crc.reset()
        crc.update(name)
        crc.update(data)
        out.write(ByteArray(4).also { putInt(it, 0, crc.value.toInt()) })
    }

    private fun putInt(into: ByteArray, at: Int, v: Int) {
        into[at] = (v ushr 24).toByte()
        into[at + 1] = (v ushr 16).toByte()
        into[at + 2] = (v ushr 8).toByte()
        into[at + 3] = v.toByte()
    }
}
