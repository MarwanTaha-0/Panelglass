package com.smnexstudio.panelglass.core.render

import java.io.OutputStream
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * A baseline JPEG written a few rows at a time.
 *
 * A page longer than the pixel budget is analysed at half size, and the file the user keeps has to be the page's own
 * size. The platform encoder needs the whole image in memory, which on a long page is exactly the allocation the budget
 * exists to avoid. This writes the same picture in MCU rows: eight rows in, eight rows encoded, nothing else held.
 *
 * Baseline, 4:4:4 (no chroma subsampling, so no colour bleeds between the pixels this page's line art sits on), one
 * quantisation table and one pair of Huffman tables used by all three components: a legal baseline stream every decoder
 * reads, at the quality the Studio writes.
 */
class StreamingJpeg(
    private val out: OutputStream,
    private val width: Int,
    private val height: Int,
    quality: Int = 90,
) {
    private val bits = BitWriter(out)
    private val quant = quantTable(quality)
    private val yRow = ByteArray(width * 8)
    private val cbRow = ByteArray(width * 8)
    private val crRow = ByteArray(width * 8)
    private val pending = IntArray(width * 8)
    private var pendingRows = 0
    private var dcY = 0
    private var dcCb = 0
    private var dcCr = 0
    private var started = false

    /** Appends [rowCount] rows of ARGB pixels: [argb] holds whole rows of [width]. */
    fun writeRows(argb: IntArray, rowCount: Int) {
        if (!started) { writeHeader(); started = true }
        var r = 0
        while (r < rowCount) {
            val take = minOf(8 - pendingRows, rowCount - r)
            System.arraycopy(argb, r * width, pending, pendingRows * width, take * width)
            pendingRows += take
            r += take
            if (pendingRows == 8) { encodeMcuRow(pending); pendingRows = 0 }
        }
    }

    /** Pads the last partial MCU row with the row above it and closes the stream. */
    fun finish() {
        if (!started) { writeHeader(); started = true }
        if (pendingRows > 0) {
            // The decoder is told the real height, so the padded rows are written but never shown: the last row is
            // repeated rather than left black, which would show as a dark line in a viewer that ignores the height.
            val last = (pendingRows - 1) * width
            for (row in pendingRows until 8) System.arraycopy(pending, last, pending, row * width, width)
            encodeMcuRow(pending)
            pendingRows = 0
        }
        // The last symbols are padded with 1-bits to a whole byte, as JPEG specifies: a byte left half-written would
        // drop the end of the final block, and the last MCU of the page would decode wrong.
        bits.flush()
        out.write(0xFF); out.write(0xD9)
        out.flush()
    }

    private fun encodeMcuRow(rows: IntArray) {
        for (y in 0 until 8) {
            val base = y * width
            for (x in 0 until width) {
                val p = rows[base + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                // Y is shifted to the range the DCT wants; the two colour differences are already centred on zero.
                yRow[base + x] = level((0.299 * r + 0.587 * g + 0.114 * b) - 128.0)
                cbRow[base + x] = (-0.168736 * r - 0.331264 * g + 0.5 * b).roundToInt().coerceIn(-128, 127).toByte()
                crRow[base + x] = (0.5 * r - 0.418688 * g - 0.081312 * b).roundToInt().coerceIn(-128, 127).toByte()
            }
        }
        var x = 0
        while (x < width) {
            dcY = encodeBlock(yRow, x, dcY)
            dcCb = encodeBlock(cbRow, x, dcCb)
            dcCr = encodeBlock(crRow, x, dcCr)
            x += 8
        }
    }

    private val block = FloatArray(64)
    private val tmp = FloatArray(64)
    private val coef = IntArray(64)

    private fun encodeBlock(component: ByteArray, x: Int, previousDc: Int): Int {
        for (y in 0 until 8) {
            val base = y * width + x
            for (i in 0 until 8) block[y * 8 + i] = component[base + i].toFloat()
        }
        forwardDct(block)
        for (i in 0 until 64) coef[i] = (block[i] / quant[i]).roundToInt()
        val dc = coef[0]
        encodeDc(dc - previousDc)
        var run = 0
        for (i in 1 until 64) {
            val v = coef[ZIGZAG[i]]
            if (v == 0) { run++; continue }
            while (run > 15) { writeSymbol(0xF0); run -= 16 }
            val size = category(v)
            writeSymbol((run shl 4) or size)
            bits.writeValue(v, size)
            run = 0
        }
        if (run > 0) writeSymbol(0x00)
        return dc
    }

    private fun encodeDc(diff: Int) {
        if (diff == 0) { bits.write(DC_CODE[0], DC_BITS[0]); return }
        val size = category(diff)
        bits.write(DC_CODE[size], DC_BITS[size])
        bits.writeValue(diff, size)
    }

    private fun writeSymbol(symbol: Int) {
        val code = AC_CODE[symbol]
        val len = AC_BITS[symbol]
        bits.write(code, len)
    }

    private fun category(v: Int): Int {
        var a = if (v < 0) -v else v
        var n = 0
        while (a != 0) { n++; a = a shr 1 }
        return n
    }

    /** A component sample, rounded into the range the DCT wants. */
    private fun level(v: Double): Byte = v.roundToInt().coerceIn(-128, 127).toByte()

    private fun writeHeader() {
        out.write(0xFF); out.write(0xD8) // SOI
        // JFIF, so a decoder that reads the colour space from the file knows what it has.
        out.write(byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0, 16, 0x4A, 0x46, 0x49, 0x46, 0, 1, 1, 0, 0, 1, 0, 1, 0, 0))
        // DQT: one table, the standard luminance table scaled for the quality, written in zigzag order.
        out.write(0xFF); out.write(0xDB); out.write(0); out.write(67); out.write(0)
        for (i in 0 until 64) out.write(quant[ZIGZAG[i]])
        // SOF0: 8-bit, three components, all 1×1 (4:4:4), all using table 0.
        out.write(0xFF); out.write(0xC0); out.write(0); out.write(17); out.write(8)
        out.write((height shr 8) and 0xFF); out.write(height and 0xFF)
        out.write((width shr 8) and 0xFF); out.write(width and 0xFF)
        out.write(3)
        for (c in 1..3) { out.write(c); out.write(0x11); out.write(0) }
        // DHT: the DC and the AC table, both table 0.
        writeHuffman(DC_LENGTHS, DC_VALUES, ac = false)
        writeHuffman(AC_LENGTHS, AC_VALUES, ac = true)
        // SOS
        out.write(0xFF); out.write(0xDA); out.write(0); out.write(12); out.write(3)
        for (c in 1..3) { out.write(c); out.write(0) }
        out.write(0); out.write(63); out.write(0)
    }

    private fun writeHuffman(lengths: IntArray, values: IntArray, ac: Boolean) {
        val size = 2 + 1 + 16 + values.size
        out.write(0xFF); out.write(0xC4)
        out.write((size shr 8) and 0xFF); out.write(size and 0xFF)
        out.write(if (ac) 0x10 else 0x00)
        for (i in 0 until 16) out.write(lengths[i])
        for (v in values) out.write(v)
    }

    /** MSB-first bit writer with JPEG's byte stuffing. */
    private class BitWriter(private val out: OutputStream) {
        private var buffer = 0
        private var count = 0

        fun write(code: Int, length: Int) {
            for (i in length - 1 downTo 0) bit((code shr i) and 1)
        }

        /** The [size] low bits of [value]: a negative value is written as its one's complement, as JPEG defines it. */
        fun writeValue(value: Int, size: Int) {
            val v = if (value < 0) value - 1 + (1 shl size) else value
            write(v, size)
        }

        /** Pads the last byte with 1-bits and writes it. */
        fun flush() {
            if (count == 0) return
            buffer = (buffer shl (8 - count)) or ((1 shl (8 - count)) - 1)
            out.write(buffer)
            if (buffer == 0xFF) out.write(0)
            buffer = 0
            count = 0
        }

        private fun bit(b: Int) {
            buffer = (buffer shl 1) or b
            count++
            if (count == 8) {
                out.write(buffer)
                if (buffer == 0xFF) out.write(0)
                buffer = 0
                count = 0
            }
        }
    }

    private companion object {
        /** The standard luminance quantisation table, in natural order. */
        val BASE_QUANT = intArrayOf(
            16, 11, 10, 16, 24, 40, 51, 61,
            12, 12, 14, 19, 26, 58, 60, 55,
            14, 13, 16, 24, 40, 57, 69, 56,
            14, 17, 22, 29, 51, 87, 80, 62,
            18, 22, 37, 56, 68, 109, 103, 77,
            24, 35, 55, 64, 81, 104, 113, 92,
            49, 64, 78, 87, 103, 121, 120, 101,
            72, 92, 95, 98, 112, 100, 103, 99,
        )

        /** Zigzag index to natural index. */
        val ZIGZAG = intArrayOf(
            0, 1, 8, 16, 9, 2, 3, 10, 17, 24, 32, 25, 18, 11, 4, 5,
            12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13, 6, 7, 14, 21, 28,
            35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51,
            58, 59, 52, 45, 38, 31, 39, 46, 53, 60, 61, 54, 47, 55, 62, 63,
        )

        fun quantTable(quality: Int): IntArray {
            val q = quality.coerceIn(1, 100)
            val scale = if (q < 50) 5000 / q else 200 - q * 2
            return IntArray(64) { i -> ((BASE_QUANT[i] * scale + 50) / 100).coerceIn(1, 255) }
        }

        val DC_LENGTHS = intArrayOf(0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0)
        val DC_VALUES = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)

        val AC_LENGTHS = intArrayOf(0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7d)
        val AC_VALUES = intArrayOf(
            0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12, 0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07,
            0x22, 0x71, 0x14, 0x32, 0x81, 0x91, 0xa1, 0x08, 0x23, 0x42, 0xb1, 0xc1, 0x15, 0x52, 0xd1, 0xf0,
            0x24, 0x33, 0x62, 0x72, 0x82, 0x09, 0x0a, 0x16, 0x17, 0x18, 0x19, 0x1a, 0x25, 0x26, 0x27, 0x28,
            0x29, 0x2a, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49,
            0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69,
            0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7a, 0x83, 0x84, 0x85, 0x86, 0x87, 0x88, 0x89,
            0x8a, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98, 0x99, 0x9a, 0xa2, 0xa3, 0xa4, 0xa5, 0xa6, 0xa7,
            0xa8, 0xa9, 0xaa, 0xb2, 0xb3, 0xb4, 0xb5, 0xb6, 0xb7, 0xb8, 0xb9, 0xba, 0xc2, 0xc3, 0xc4, 0xc5,
            0xc6, 0xc7, 0xc8, 0xc9, 0xca, 0xd2, 0xd3, 0xd4, 0xd5, 0xd6, 0xd7, 0xd8, 0xd9, 0xda, 0xe1, 0xe2,
            0xe3, 0xe4, 0xe5, 0xe6, 0xe7, 0xe8, 0xe9, 0xea, 0xf1, 0xf2, 0xf3, 0xf4, 0xf5, 0xf6, 0xf7, 0xf8,
            0xf9, 0xfa,
        )

        /** Symbol value to code and code length, built from the lengths above so the table is written once. */
        val DC_CODE = IntArray(256)
        val DC_BITS = IntArray(256)
        val AC_CODE = IntArray(256)
        val AC_BITS = IntArray(256)

        init {
            build(DC_LENGTHS, DC_VALUES, DC_CODE, DC_BITS)
            build(AC_LENGTHS, AC_VALUES, AC_CODE, AC_BITS)
        }

        fun build(lengths: IntArray, values: IntArray, code: IntArray, bits: IntArray) {
            var c = 0
            var k = 0
            for (len in 1..16) {
                repeat(lengths[len - 1]) {
                    val symbol = values[k]
                    code[symbol] = c
                    bits[symbol] = len
                    c++
                    k++
                }
                c = c shl 1
            }
        }

        val SQRT_HALF = 0.7071067811865476
        val COS: Array<DoubleArray> = Array(8) { x -> DoubleArray(8) { u -> cos((2 * x + 1) * u * Math.PI / 16.0) } }

        /** The forward DCT of one 8×8 block in place: separable, natural order, the /4 and the two 1/√2 folded in. */
        fun forwardDct(block: FloatArray) {
            val tmp = FloatArray(64)
            for (y in 0 until 8) {
                for (u in 0 until 8) {
                    var s = 0.0
                    for (x in 0 until 8) s += block[y * 8 + x] * COS[x][u]
                    tmp[y * 8 + u] = (s * if (u == 0) SQRT_HALF else 1.0).toFloat()
                }
            }
            for (u in 0 until 8) {
                for (v in 0 until 8) {
                    var s = 0.0
                    for (y in 0 until 8) s += tmp[y * 8 + u] * COS[y][v]
                    block[v * 8 + u] = (0.25 * (if (v == 0) SQRT_HALF else 1.0) * s).toFloat()
                }
            }
        }
    }
}
