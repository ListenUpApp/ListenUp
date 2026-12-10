package com.calypsan.listenup.server.imaging

import com.calypsan.listenup.server.compression.inflated
import kotlinx.io.Buffer
import kotlinx.io.buffered
import kotlinx.io.readByteArray

/**
 * Decodes an 8-bit truecolour PNG into a [PixelBuffer], or returns `null` if it cannot.
 *
 * **Null is a first-class answer.** A cover we cannot decode keeps serving its original bytes, so
 * declining is a normal outcome rather than an error: an exception escaping here would fail a
 * library scan over one odd file. Every unsupported variant and every malformed stream leaves by
 * the same door.
 *
 * Supported: colour types 2 (RGB) and 6 (RGBA) at bit depth 8, non-interlaced. Palette, greyscale,
 * 16-bit and Adam7-interlaced PNGs decline — together they are a rounding error in a cover corpus
 * (2 of 1195 files are PNG at all), and each would be dead weight until something needs it.
 */
@Suppress("ReturnCount")
internal fun decodePng(bytes: ByteArray): PixelBuffer? {
    if (!hasPngSignature(bytes)) return null

    var offset = PNG_SIGNATURE.size
    var header: PngHeader? = null
    val compressed = Buffer()

    // Chunk walk. IDAT may be split across any number of chunks and must be concatenated *before*
    // inflating — the compressed stream spans them, so decompressing each one alone would fail.
    //
    // The bounds are computed in Long: a declared length just under Int.MAX_VALUE would wrap an Int
    // sum negative and walk straight past the end-of-file check. Indices convert back to Int only
    // once the check has proven they fit.
    while (offset.toLong() + CHUNK_OVERHEAD <= bytes.size) {
        val length = readBigEndianInt(bytes, offset)
        if (length < 0) return null
        val type = readChunkType(bytes, offset + LENGTH_FIELD_BYTES)
        val dataStart = offset.toLong() + LENGTH_FIELD_BYTES + TYPE_FIELD_BYTES
        val chunkEnd = dataStart + length + CRC_FIELD_BYTES
        if (chunkEnd > bytes.size) return null
        val dataOffset = dataStart.toInt()

        when (type) {
            "IHDR" -> header = parsePngHeader(bytes, dataOffset, length) ?: return null
            "IDAT" -> compressed.write(bytes, dataOffset, dataOffset + length)
            "IEND" -> return header?.let { inflateAndUnfilter(it, compressed) }
        }

        offset = chunkEnd.toInt()
    }

    // No IEND: the file was truncated mid-stream.
    return null
}

/** IHDR fields this decoder acts on. */
private data class PngHeader(
    val width: Int,
    val height: Int,
    val channels: Int,
)

private fun parsePngHeader(
    bytes: ByteArray,
    at: Int,
    length: Int,
): PngHeader? {
    if (length < IHDR_LENGTH) return null
    val width = readBigEndianInt(bytes, at)
    val height = readBigEndianInt(bytes, at + LENGTH_FIELD_BYTES)
    val bitDepth = readUByte(bytes, at + IHDR_BIT_DEPTH)
    val colourType = readUByte(bytes, at + IHDR_COLOUR_TYPE)
    val interlace = readUByte(bytes, at + IHDR_INTERLACE)

    if (width <= 0 || height <= 0) return null
    // Refused here, before the raster these two numbers describe is ever sized.
    if (width.toLong() * height.toLong() > MAX_DECODABLE_PIXELS) return null
    if (bitDepth != SUPPORTED_BIT_DEPTH) return null
    if (interlace != INTERLACE_NONE) return null

    val channels =
        when (colourType) {
            COLOUR_TYPE_RGB -> RGB_CHANNELS
            COLOUR_TYPE_RGBA -> RGBA_CHANNELS
            else -> return null
        }
    return PngHeader(width, height, channels)
}

/**
 * Inflates the concatenated IDAT payload and reverses the per-scanline filters.
 *
 * IDAT carries a **zlib** stream, while our [inflated] is raw DEFLATE by design — so the 2-byte
 * zlib header is skipped here. The trailing Adler-32 is simply not read: we stop at the byte count
 * the header says the image must be, and a stream that cannot supply it throws, which is caught.
 */
@Suppress("TooGenericExceptionCaught")
private fun inflateAndUnfilter(
    header: PngHeader,
    compressed: Buffer,
): PixelBuffer? {
    val zlibHeader = ByteArray(ZLIB_HEADER_BYTES)
    return try {
        if (compressed.size < ZLIB_HEADER_BYTES) return null
        val _ = compressed.readAtMostTo(zlibHeader, 0, ZLIB_HEADER_BYTES)
        if (zlibHeader[0].toInt() and ZLIB_METHOD_MASK != ZLIB_DEFLATE_METHOD) return null

        // Long arithmetic from header-declared values: an Int product here could wrap to a small
        // positive number and pass a size check it should have failed.
        val stride = header.width.toLong() * header.channels
        val rawSize = header.height.toLong() * (FILTER_BYTE + stride)
        if (rawSize > MAX_RAW_IMAGE_BYTES) return null
        // The raster the header declares is the exact inflate budget: a stream that wants to produce
        // more is not this image, and it declines here instead of being buffered.
        val raw =
            compressed
                .inflated(maxOutputBytes = rawSize)
                .buffered()
                .readByteArray(rawSize.toInt())

        unfilter(header, raw, stride.toInt())
    } catch (_: Exception) {
        // Truncated, corrupt, or a stream shorter than the header promised — all the same answer.
        null
    }
}

/**
 * Reverses PNG's five scanline filters in place, then packs to RGBA.
 *
 * Each filter predicts a byte from its left neighbour (`a`), the byte above (`b`) and the byte
 * above-left (`c`); reconstruction adds the prediction back. `a` and `c` are zero on the first
 * pixel of a row and `b` is zero on the first row, which is what makes the top-left corner work
 * without a special case.
 */
private fun unfilter(
    header: PngHeader,
    raw: ByteArray,
    stride: Int,
): PixelBuffer? {
    val bpp = header.channels
    val current = ByteArray(stride)
    val prior = ByteArray(stride)
    val out = IntArray(header.width * header.height)

    var read = 0
    for (y in 0 until header.height) {
        val filter = readUByte(raw, read++)
        raw.copyInto(destination = current, destinationOffset = 0, startIndex = read, endIndex = read + stride)
        read += stride

        for (i in 0 until stride) {
            val a = if (i >= bpp) readUByte(current, i - bpp) else 0
            val b = readUByte(prior, i)
            val c = if (i >= bpp) readUByte(prior, i - bpp) else 0
            val predicted =
                when (filter) {
                    FILTER_NONE -> 0
                    FILTER_SUB -> a
                    FILTER_UP -> b
                    FILTER_AVERAGE -> (a + b) / 2
                    FILTER_PAETH -> paethPredictor(a, b, c)
                    else -> return null
                }
            current[i] = (readUByte(current, i) + predicted).toByte()
        }

        for (x in 0 until header.width) {
            val at = x * bpp
            out[y * header.width + x] =
                packPixel(
                    alpha = if (bpp == RGBA_CHANNELS) readUByte(current, at + ALPHA_OFFSET) else OPAQUE,
                    red = readUByte(current, at),
                    green = readUByte(current, at + 1),
                    blue = readUByte(current, at + 2),
                )
        }

        current.copyInto(prior)
    }

    return PixelBuffer(header.width, header.height, out)
}

/** PNG's Paeth predictor: whichever of the three neighbours is closest to `a + b - c`. */
private fun paethPredictor(
    a: Int,
    b: Int,
    c: Int,
): Int {
    val p = a + b - c
    val pa = kotlin.math.abs(p - a)
    val pb = kotlin.math.abs(p - b)
    val pc = kotlin.math.abs(p - c)
    return if (pa <= pb && pa <= pc) {
        a
    } else if (pb <= pc) {
        b
    } else {
        c
    }
}

private fun hasPngSignature(bytes: ByteArray): Boolean =
    bytes.size > PNG_SIGNATURE.size && PNG_SIGNATURE.indices.all { bytes[it] == PNG_SIGNATURE[it] }

private fun readBigEndianInt(
    bytes: ByteArray,
    at: Int,
): Int {
    var value = 0
    for (i in 0 until LENGTH_FIELD_BYTES) value = value shl BITS_PER_BYTE or readUByte(bytes, at + i)
    return value
}

private fun readChunkType(
    bytes: ByteArray,
    at: Int,
): String = buildString { for (i in 0 until TYPE_FIELD_BYTES) append(readUByte(bytes, at + i).toChar()) }

private val PNG_SIGNATURE =
    byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

private const val LENGTH_FIELD_BYTES = 4
private const val TYPE_FIELD_BYTES = 4
private const val CRC_FIELD_BYTES = 4
private const val CHUNK_OVERHEAD = LENGTH_FIELD_BYTES + TYPE_FIELD_BYTES + CRC_FIELD_BYTES
private const val IHDR_LENGTH = 13
private const val IHDR_BIT_DEPTH = 8
private const val IHDR_COLOUR_TYPE = 9
private const val IHDR_INTERLACE = 12
private const val ALPHA_OFFSET = 3
private const val SUPPORTED_BIT_DEPTH = 8
private const val INTERLACE_NONE = 0
private const val COLOUR_TYPE_RGB = 2
private const val COLOUR_TYPE_RGBA = 6
private const val RGB_CHANNELS = 3
private const val RGBA_CHANNELS = 4
private const val ZLIB_HEADER_BYTES = 2
private const val ZLIB_METHOD_MASK = 0x0F
private const val ZLIB_DEFLATE_METHOD = 8
private const val FILTER_BYTE = 1

/**
 * Largest unfiltered raster this decoder will read, derived from [MAX_DECODABLE_PIXELS]: every pixel's
 * four RGBA channels plus, in the worst case of a one-pixel-wide image, one filter byte per pixel.
 * A header that passed the pixel cap can never exceed it — this is the belt to that cap's braces,
 * sized so it declines nothing the cap admits.
 */
private const val MAX_RAW_IMAGE_BYTES: Long = MAX_DECODABLE_PIXELS * (RGBA_CHANNELS + FILTER_BYTE)
private const val FILTER_NONE = 0
private const val FILTER_SUB = 1
private const val FILTER_UP = 2
private const val FILTER_AVERAGE = 3
private const val FILTER_PAETH = 4
private const val OPAQUE = 255
