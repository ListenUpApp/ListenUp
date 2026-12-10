package com.calypsan.listenup.server.imaging

/**
 * One colour component of a JPEG frame.
 *
 * Carries mutable per-scan decoding state; it is an object with identity, not a value.
 */
@Suppress("UseDataClass")
internal class JpegComponent(
    val id: Int,
    val horizontalSampling: Int,
    val verticalSampling: Int,
    val quantTable: Int,
) {
    /** DC/AC entropy tables for the scan currently being read; reassigned per scan. */
    var dcTable: JpegHuffmanTable? = null
    var acTable: JpegHuffmanTable? = null

    /** Running DC predictor — DC is coded as a delta from the previous block of this component. */
    var dcPredictor: Int = 0

    /** Dequantised DC (and low-frequency AC) coefficients, one block-worth per block. */
    var coefficients: IntArray = IntArray(0)
    var blocksPerLine: Int = 0
    var blocksPerColumn: Int = 0
}

/** The frame header: SOF0 (baseline) or SOF2 (progressive). */
internal data class JpegFrame(
    val progressive: Boolean,
    val width: Int,
    val height: Int,
    val components: List<JpegComponent>,
) {
    val maxHorizontalSampling: Int = components.maxOf { it.horizontalSampling }
    val maxVerticalSampling: Int = components.maxOf { it.verticalSampling }

    /** MCUs across and down — an MCU is one full sampling cycle of every component. */
    val mcusPerLine: Int = ceilDiv(width, maxHorizontalSampling * DCT_SIZE)
    val mcusPerColumn: Int = ceilDiv(height, maxVerticalSampling * DCT_SIZE)
}

/**
 * A canonical JPEG Huffman table, expanded for decoding.
 *
 * JPEG codes are canonical: all codes of a given length are consecutive. Rather than build a tree,
 * [minCode]/[maxCode]/[valuePointer] index by code length, which is the classic table-driven
 * formulation from the specification and avoids allocating a node per symbol.
 */
internal class JpegHuffmanTable(
    counts: IntArray,
    val values: IntArray,
) {
    val minCode = IntArray(MAX_CODE_LENGTH + 1)
    val maxCode = IntArray(MAX_CODE_LENGTH + 1) { -1 }
    val valuePointer = IntArray(MAX_CODE_LENGTH + 1)

    init {
        var code = 0
        var index = 0
        for (length in 1..MAX_CODE_LENGTH) {
            valuePointer[length] = index
            minCode[length] = code
            code += counts[length - 1]
            index += counts[length - 1]
            maxCode[length] = if (counts[length - 1] > 0) code - 1 else -1
            code = code shl 1
        }
    }
}

/**
 * Reads the marker segments preceding entropy-coded data.
 *
 * Returns null for anything this decoder does not handle — arithmetic coding, hierarchical or
 * lossless modes, 12-bit precision — rather than guessing, because a wrong guess here produces a
 * plausible-looking but wrong image, which is worse than no derivative at all.
 */
@Suppress("ReturnCount")
internal fun parseJpegSegments(bytes: ByteArray): JpegSegments? {
    if (bytes.size < MIN_JPEG_BYTES) return null
    if (readUShort(bytes, 0) != MARKER_SOI) return null

    val quantTables = arrayOfNulls<IntArray>(MAX_TABLES)
    val dcTables = arrayOfNulls<JpegHuffmanTable>(MAX_TABLES)
    val acTables = arrayOfNulls<JpegHuffmanTable>(MAX_TABLES)
    var frame: JpegFrame? = null
    var restartInterval = 0
    val scans = mutableListOf<JpegScan>()

    var offset = MARKER_BYTES
    while (offset + MARKER_BYTES <= bytes.size) {
        if (readUByte(bytes, offset) != MARKER_PREFIX) return null
        val marker = MARKER_PREFIX shl BITS_PER_BYTE or readUByte(bytes, offset + 1)
        offset += MARKER_BYTES

        if (marker == MARKER_EOI) break
        val segmentEnd = segmentEndAt(bytes, offset) ?: return null
        val segmentStart = offset + SEGMENT_LENGTH_BYTES

        when (marker) {
            MARKER_DQT -> {
                val tables = readQuantTables(bytes = bytes, start = segmentStart, end = segmentEnd, into = quantTables)
                if (tables == null) return null
            }

            MARKER_DHT -> {
                val tables =
                    readHuffmanTables(
                        bytes = bytes,
                        start = segmentStart,
                        end = segmentEnd,
                        dcTables = dcTables,
                        acTables = acTables,
                    )
                if (tables == null) return null
            }

            MARKER_DRI -> {
                restartInterval = readUShort(bytes, segmentStart)
            }

            MARKER_SOF0, MARKER_SOF1, MARKER_SOF2 -> {
                // A second frame header means a hierarchical image, which we do not reconstruct.
                if (frame != null) return null
                frame = readFrameHeader(bytes, segmentStart, progressive = marker == MARKER_SOF2) ?: return null
            }

            MARKER_SOS -> {
                // Each scan is a full walk of the block grid, so their number is a cost the file chooses.
                if (scans.size == MAX_SCANS) return null
                val scan =
                    readScan(
                        bytes = bytes,
                        start = segmentStart,
                        end = segmentEnd,
                        frame = frame,
                        dcTables = dcTables,
                        acTables = acTables,
                    ) ?: return null
                scans += scan
                offset = scan.dataEnd
                continue
            }

            // Arithmetic coding, hierarchical and lossless frames: not decoded, not guessed at.
            MARKER_SOF3, MARKER_SOF5, MARKER_SOF6, MARKER_SOF7, MARKER_SOF9, MARKER_SOF10,
            MARKER_SOF11, MARKER_SOF13, MARKER_SOF14, MARKER_SOF15,
            -> {
                return null
            }
        }

        offset = segmentEnd
    }

    val decoded = frame ?: return null
    if (scans.isEmpty()) return null
    return JpegSegments(frame = decoded, quantTables = quantTables, restartInterval = restartInterval, scans = scans)
}

/**
 * Index one past the segment whose length field starts at [offset], or null when the length is
 * missing, shorter than the field itself, or runs past the end of [bytes].
 */
private fun segmentEndAt(
    bytes: ByteArray,
    offset: Int,
): Int? {
    if (offset + MARKER_BYTES > bytes.size) return null
    val length = readUShort(bytes, offset)
    val end = offset + length
    return if (length >= SEGMENT_LENGTH_BYTES && end <= bytes.size) end else null
}

/** Reads one DQT segment, which may carry several tables back to back. */
@Suppress("ReturnCount")
private fun readQuantTables(
    bytes: ByteArray,
    start: Int,
    end: Int,
    into: Array<IntArray?>,
): Unit? {
    var at = start
    while (at < end) {
        val precision = highNibble(readUByte(bytes, at))
        val id = lowNibble(readUByte(bytes, at))
        if (id >= MAX_TABLES) return null
        at++
        // 16-bit quantisation tables accompany 12-bit precision, which we do not decode.
        if (precision != QUANT_PRECISION_8BIT) return null
        if (at + BLOCK_COEFFICIENTS > end) return null
        into[id] = IntArray(BLOCK_COEFFICIENTS) { readUByte(bytes, at + it) }
        at += BLOCK_COEFFICIENTS
    }
    return Unit
}

/** Reads one DHT segment, which may carry several tables back to back. */
@Suppress("ReturnCount")
private fun readHuffmanTables(
    bytes: ByteArray,
    start: Int,
    end: Int,
    dcTables: Array<JpegHuffmanTable?>,
    acTables: Array<JpegHuffmanTable?>,
): Unit? {
    var at = start
    while (at < end) {
        val classAndId = readUByte(bytes, at)
        val tableClass = highNibble(classAndId)
        val id = lowNibble(classAndId)
        if (id >= MAX_TABLES) return null
        at++
        if (at + MAX_CODE_LENGTH > end) return null
        val counts = IntArray(MAX_CODE_LENGTH) { readUByte(bytes, at + it) }
        at += MAX_CODE_LENGTH
        val total = counts.sum()
        if (at + total > end) return null
        val values = IntArray(total) { readUByte(bytes, at + it) }
        at += total
        val table = JpegHuffmanTable(counts, values)
        if (tableClass == HUFFMAN_CLASS_DC) dcTables[id] = table else acTables[id] = table
    }
    return Unit
}

/** Reads a SOF0/SOF1/SOF2 header: image size and the components' sampling factors. */
@Suppress("ReturnCount")
private fun readFrameHeader(
    bytes: ByteArray,
    start: Int,
    progressive: Boolean,
): JpegFrame? {
    if (readUByte(bytes, start) != SUPPORTED_PRECISION) return null
    val height = readUShort(bytes, start + 1)
    val width = readUShort(bytes, start + 3)
    val componentCount = readUByte(bytes, start + 5)
    if (width <= 0 || height <= 0) return null
    // Refused here, before allocateCoefficients sizes three IntArrays from these two numbers.
    if (width.toLong() * height.toLong() > MAX_DECODABLE_PIXELS) return null
    if (componentCount != GREYSCALE_COMPONENTS && componentCount != YCBCR_COMPONENTS) return null

    val components =
        (0 until componentCount).map { index ->
            val at = start + FRAME_HEADER_BYTES + index * COMPONENT_ENTRY_BYTES
            if (at + 2 >= bytes.size) return null
            val sampling = readUByte(bytes, at + 1)
            JpegComponent(
                id = readUByte(bytes, at),
                horizontalSampling = highNibble(sampling),
                verticalSampling = lowNibble(sampling),
                quantTable = readUByte(bytes, at + 2),
            )
        }
    // A zero sampling factor would divide the block grid by zero.
    if (components.any { it.horizontalSampling == 0 || it.verticalSampling == 0 }) return null
    return JpegFrame(progressive = progressive, width = width, height = height, components = components)
}

/**
 * Everything the entropy stage needs, gathered from the marker segments.
 *
 * Holds an Array<IntArray?>: data-class equality would compare the arrays by identity, which is misleading.
 */
@Suppress("UseDataClass")
internal class JpegSegments(
    val frame: JpegFrame,
    val quantTables: Array<IntArray?>,
    val restartInterval: Int,
    val scans: List<JpegScan>,
)

/**
 * One SOS segment: which components it codes, the entropy tables it codes them with, and (for
 * progressive) which coefficients.
 *
 * The tables are **resolved here, not by id at decode time**, because a DHT redefines a table slot
 * for the scans that follow it — and a progressive file redefines them constantly. Keeping one
 * table per id and reading it after the whole file is parsed hands every scan the *last*
 * definition, which is how the chroma AC scans came to be decoded with a later scan's
 * end-of-band-only table and dropped all their coefficients.
 */
internal data class JpegScan(
    val componentIndices: List<Int>,
    val dcTables: List<JpegHuffmanTable?>,
    val acTables: List<JpegHuffmanTable?>,
    val spectralStart: Int,
    val spectralEnd: Int,
    val approximationHigh: Int,
    val approximationLow: Int,
    val dataStart: Int = 0,
    val dataEnd: Int = 0,
)

/**
 * Reads one SOS segment — its header between [start] and [end] — and locates its entropy data, which runs from the
 * end of the header to the next marker that is not a stuffed 0xFF00 or a restart marker. Null when no [frame]
 * header came first or the scan header is malformed.
 */
private fun readScan(
    bytes: ByteArray,
    start: Int,
    end: Int,
    frame: JpegFrame?,
    dcTables: Array<JpegHuffmanTable?>,
    acTables: Array<JpegHuffmanTable?>,
): JpegScan? {
    if (frame == null) return null
    val header =
        parseScanHeader(
            bytes = bytes,
            start = start,
            end = end,
            frame = frame,
            dcTables = dcTables,
            acTables = acTables,
        )
            ?: return null
    return header.copy(dataStart = end, dataEnd = findEntropyEnd(bytes, end))
}

private fun parseScanHeader(
    bytes: ByteArray,
    start: Int,
    end: Int,
    frame: JpegFrame,
    dcTables: Array<JpegHuffmanTable?>,
    acTables: Array<JpegHuffmanTable?>,
): JpegScan? {
    val count = readUByte(bytes, start)
    if (count == 0 || start + 1 + count * SCAN_ENTRY_BYTES + SCAN_TAIL_BYTES > end) return null

    val indices = mutableListOf<Int>()
    val scanDcTables = mutableListOf<JpegHuffmanTable?>()
    val scanAcTables = mutableListOf<JpegHuffmanTable?>()
    for (i in 0 until count) {
        val at = start + 1 + i * SCAN_ENTRY_BYTES
        val componentId = readUByte(bytes, at)
        val index = frame.components.indexOfFirst { it.id == componentId }
        if (index < 0) return null
        indices += index
        // An id outside the table array, or one never defined, resolves to null and declines later
        // — a scan only touches the class of table its spectral band actually needs.
        scanDcTables += dcTables.getOrNull(highNibble(readUByte(bytes, at + 1)))
        scanAcTables += acTables.getOrNull(lowNibble(readUByte(bytes, at + 1)))
    }

    val tail = start + 1 + count * SCAN_ENTRY_BYTES
    val approximation = readUByte(bytes, tail + 2)
    return JpegScan(
        componentIndices = indices,
        dcTables = scanDcTables,
        acTables = scanAcTables,
        spectralStart = readUByte(bytes, tail),
        spectralEnd = readUByte(bytes, tail + 1),
        approximationHigh = highNibble(approximation),
        approximationLow = lowNibble(approximation),
    )
}

/**
 * Finds where an entropy-coded segment ends.
 *
 * Inside entropy data a literal `0xFF` byte is stuffed as `0xFF00`, and restart markers
 * (`0xFFD0`–`0xFFD7`) are part of the stream. Any other `0xFF`-prefixed marker terminates it.
 */
private fun findEntropyEnd(
    bytes: ByteArray,
    from: Int,
): Int {
    var at = from
    while (at + 1 < bytes.size) {
        if (readUByte(bytes, at) == MARKER_PREFIX) {
            val next = readUByte(bytes, at + 1)
            val isStuffedByte = next == 0
            val isRestart = next in RESTART_MARKER_LOW..RESTART_MARKER_HIGH
            if (!isStuffedByte && !isRestart) return at
        }
        at++
    }
    return bytes.size
}

internal fun ceilDiv(
    value: Int,
    divisor: Int,
): Int = (value + divisor - 1) / divisor

internal const val DCT_SIZE = 8
internal const val BLOCK_COEFFICIENTS = 64
internal const val MAX_CODE_LENGTH = 16
internal const val MARKER_PREFIX = 0xFF
internal const val RESTART_MARKER_LOW = 0xD0
internal const val RESTART_MARKER_HIGH = 0xD7

private const val MIN_JPEG_BYTES = 4
private const val MARKER_BYTES = 2
private const val SEGMENT_LENGTH_BYTES = 2
private const val FRAME_HEADER_BYTES = 6
private const val COMPONENT_ENTRY_BYTES = 3
private const val SCAN_ENTRY_BYTES = 2
private const val SCAN_TAIL_BYTES = 3
private const val QUANT_PRECISION_8BIT = 0
private const val HUFFMAN_CLASS_DC = 0
private const val MAX_TABLES = 4

/** The most scans a file may carry; real progressive JPEGs use about ten. */
private const val MAX_SCANS = 64
private const val SUPPORTED_PRECISION = 8
private const val GREYSCALE_COMPONENTS = 1
private const val YCBCR_COMPONENTS = 3
private const val MARKER_SOI = 0xFFD8
private const val MARKER_EOI = 0xFFD9
private const val MARKER_DQT = 0xFFDB
private const val MARKER_DHT = 0xFFC4
private const val MARKER_DRI = 0xFFDD
private const val MARKER_SOS = 0xFFDA
private const val MARKER_SOF0 = 0xFFC0
private const val MARKER_SOF1 = 0xFFC1
private const val MARKER_SOF2 = 0xFFC2
private const val MARKER_SOF3 = 0xFFC3
private const val MARKER_SOF5 = 0xFFC5
private const val MARKER_SOF6 = 0xFFC6
private const val MARKER_SOF7 = 0xFFC7
private const val MARKER_SOF9 = 0xFFC9
private const val MARKER_SOF10 = 0xFFCA
private const val MARKER_SOF11 = 0xFFCB
private const val MARKER_SOF13 = 0xFFCD
private const val MARKER_SOF14 = 0xFFCE
private const val MARKER_SOF15 = 0xFFCF
