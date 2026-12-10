package com.calypsan.listenup.server.imaging

import kotlinx.io.Buffer

/**
 * Emits the marker segments that frame an entropy-coded scan — the mirror of `parseJpegSegments`.
 *
 * Every segment carries its own length, and every length counts *itself*. That off-by-two is the
 * classic way a hand-written JPEG ends up unreadable, so the lengths are computed from the data
 * being written rather than hard-coded.
 */
internal fun Buffer.writeMarker(marker: Int) {
    writeByte(MARKER_PREFIX.toByte())
    writeByte((marker and BYTE_MASK).toByte())
}

internal fun Buffer.writeUShort(value: Int) {
    writeByte((value ushr BITS_PER_BYTE and BYTE_MASK).toByte())
    writeByte((value and BYTE_MASK).toByte())
}

/** JFIF header. Not required by the format, but its absence surprises some consumers. */
internal fun Buffer.writeJfifHeader() {
    writeMarker(MARKER_APP0)
    writeUShort(JFIF_SEGMENT_LENGTH)
    for (byte in JFIF_IDENTIFIER) writeByte(byte)
    writeByte(1) // major version
    writeByte(1) // minor version
    writeByte(0) // density units: none, pixel aspect ratio only
    writeUShort(1) // x density
    writeUShort(1) // y density
    writeByte(0) // thumbnail width
    writeByte(0) // thumbnail height
}

/** Both quantisation tables in one segment, each written in zig-zag order as the format requires. */
internal fun Buffer.writeQuantTables(
    luma: IntArray,
    chroma: IntArray,
) {
    writeMarker(MARKER_DQT)
    writeUShort(LENGTH_FIELD + 2 * (1 + BLOCK_COEFFICIENTS))
    for ([id, table] in listOf(luma, chroma).withIndex()) {
        writeByte(id.toByte()) // 8-bit precision in the high nibble, table id in the low
        for (k in 0 until BLOCK_COEFFICIENTS) writeByte(table[ZIGZAG[k]].toByte())
    }
}

/** SOF0: baseline, 8-bit, three components, luma at 2x2 sampling and chroma at 1x1 — i.e. 4:2:0. */
internal fun Buffer.writeFrameHeader(
    width: Int,
    height: Int,
) {
    writeMarker(MARKER_SOF0)
    writeUShort(LENGTH_FIELD + 1 + 2 + 2 + 1 + COMPONENT_COUNT * 3)
    writeByte(SUPPORTED_PRECISION.toByte())
    writeUShort(height)
    writeUShort(width)
    writeByte(COMPONENT_COUNT.toByte())
    writeComponent(id = COMPONENT_Y, horizontal = 2, vertical = 2, quantTable = 0)
    writeComponent(id = COMPONENT_CB, horizontal = 1, vertical = 1, quantTable = 1)
    writeComponent(id = COMPONENT_CR, horizontal = 1, vertical = 1, quantTable = 1)
}

private fun Buffer.writeComponent(
    id: Int,
    horizontal: Int,
    vertical: Int,
    quantTable: Int,
) {
    writeByte(id.toByte())
    writeByte((horizontal shl NIBBLE_BITS or vertical).toByte())
    writeByte(quantTable.toByte())
}

/** All four standard Huffman tables in one segment. */
internal fun Buffer.writeHuffmanTables() {
    val tables =
        listOf(
            Triple(HUFFMAN_CLASS_DC_ID, STANDARD_DC_LUMA_COUNTS, STANDARD_DC_LUMA_VALUES),
            Triple(HUFFMAN_CLASS_AC_ID, STANDARD_AC_LUMA_COUNTS, STANDARD_AC_LUMA_VALUES),
            Triple(HUFFMAN_CLASS_DC_ID or 1, STANDARD_DC_CHROMA_COUNTS, STANDARD_DC_CHROMA_VALUES),
            Triple(HUFFMAN_CLASS_AC_ID or 1, STANDARD_AC_CHROMA_COUNTS, STANDARD_AC_CHROMA_VALUES),
        )
    writeMarker(MARKER_DHT)
    writeUShort(LENGTH_FIELD + tables.sumOf { 1 + MAX_CODE_LENGTH + it.third.size })
    for ([classAndId, counts, values] in tables) {
        writeByte(classAndId.toByte())
        for (count in counts) writeByte(count.toByte())
        for (value in values) writeByte(value.toByte())
    }
}

/** SOS: all three components interleaved, full spectral band, no successive approximation. */
internal fun Buffer.writeScanHeader() {
    writeMarker(MARKER_SOS)
    writeUShort(LENGTH_FIELD + 1 + COMPONENT_COUNT * 2 + 3)
    writeByte(COMPONENT_COUNT.toByte())
    writeByte(COMPONENT_Y.toByte())
    writeByte(0) // DC table 0, AC table 0
    writeByte(COMPONENT_CB.toByte())
    writeByte((1 shl NIBBLE_BITS or 1).toByte()) // DC table 1, AC table 1
    writeByte(COMPONENT_CR.toByte())
    writeByte((1 shl NIBBLE_BITS or 1).toByte())
    writeByte(0) // spectral start
    writeByte((BLOCK_COEFFICIENTS - 1).toByte()) // spectral end
    writeByte(0) // approximation high/low
}

/** `JFIF\u0000`. */
private val JFIF_IDENTIFIER = byteArrayOf(0x4A, 0x46, 0x49, 0x46, 0x00)

internal const val COMPONENT_COUNT = 3
internal const val COMPONENT_Y = 1
internal const val COMPONENT_CB = 2
internal const val COMPONENT_CR = 3

private const val BYTE_MASK = 0xFF
private const val LENGTH_FIELD = 2
private const val JFIF_SEGMENT_LENGTH = 16
private const val SUPPORTED_PRECISION = 8
private const val HUFFMAN_CLASS_DC_ID = 0x00
private const val HUFFMAN_CLASS_AC_ID = 0x10
private const val MARKER_APP0 = 0xE0
private const val MARKER_DQT = 0xDB
private const val MARKER_DHT = 0xC4
private const val MARKER_SOF0 = 0xC0
private const val MARKER_SOS = 0xDA
