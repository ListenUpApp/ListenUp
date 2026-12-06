package com.calypsan.listenup.server.plugins

/**
 * The reverse proxies whose `X-Forwarded-For` the server believes, and the rule that turns a request into the
 * address of the person behind it.
 *
 * A peer outside the list is the client, whatever it forwards. A peer inside it is a proxy: its `X-Forwarded-For`
 * is read from the right, skipping proxies on the list, and the first address that is not a proxy is the client.
 * Every proxy appends the address it received the request from, so a client can only add entries to the LEFT of
 * its real address and can never be the right-most untrusted one. Anything doubtful (no header, a malformed entry
 * where the client should be) answers with the peer: a shared rate-limit bucket, never a spoofable one.
 */
class TrustedProxies private constructor(
    private val ranges: List<IpRange>,
) {
    /**
     * The address to attribute a request to, given the connection's [peer] and every `X-Forwarded-For` header
     * value in [forwardedFor], in the order they arrived.
     */
    fun clientAddress(
        peer: String,
        forwardedFor: List<String>,
    ): String {
        if (!isTrusted(peer)) return peer
        var leftmostTrusted: String? = null
        val hops = forwardedFor.flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
        for (hop in hops.asReversed()) {
            val host = hostOf(hop)
            val address = host?.let(IpAddress::parse) ?: return peer
            if (ranges.none { address in it }) return host
            leftmostTrusted = host
        }
        return leftmostTrusted ?: peer
    }

    private fun isTrusted(peer: String): Boolean {
        val address = hostOf(peer)?.let(IpAddress::parse) ?: return false
        return ranges.any { address in it }
    }

    /** Builds a [TrustedProxies] from a configuration value. */
    companion object {
        /** IPv4 and IPv6 loopback: a tunnel or proxy running on the same host. The default. */
        const val LOOPBACK = "127.0.0.1/32,::1/128"

        /**
         * Parses a comma-separated list of addresses and CIDR ranges. Blank items are ignored; an empty list
         * trusts no one.
         *
         * @throws IllegalArgumentException naming the first entry that is not an address or range, so a
         *   mistyped setting stops the server instead of silently trusting the wrong peers.
         */
        fun parse(spec: String): TrustedProxies =
            TrustedProxies(
                spec
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .map { entry ->
                        requireNotNull(IpRange.parse(entry)) {
                            "Trusted proxy entry '$entry' is not an IP address or CIDR range " +
                                "(for example 127.0.0.1, 172.17.0.0/16 or ::1/128)."
                        }
                    },
            )
    }
}

/**
 * The host part of an address as proxies and servers write it: `[v6]:port` and `v4:port` lose the port, and an
 * IPv6 zone id (`fe80::1%eth0`) is dropped. Returns null when brackets are unbalanced.
 */
private fun hostOf(raw: String): String? {
    val text = raw.trim()
    val host =
        when {
            text.startsWith('[') -> text.substring(1, text.indexOf(']').takeIf { it > 0 } ?: return null)
            text.count { it == ':' } == 1 -> text.substringBefore(':')
            else -> text
        }
    return host.substringBefore('%')
}

private const val IPV4_BYTES = 4
private const val IPV6_BYTES = 16
private const val BITS_PER_BYTE = 8
private const val BYTE_MASK = 0xFF
private const val MAX_OCTET = 255
private const val MAX_OCTET_DIGITS = 3
private const val MAX_GROUP_DIGITS = 4
private const val HEX_RADIX = 16
private const val MAX_PREFIX_DIGITS = 3
private const val MAPPED_ZERO_BYTES = 10

/** `::ffff:0:0/96`, the block IPv4-mapped IPv6 addresses live in: ten zero bytes, then two of 0xFF. */
private val MAPPED_PREFIX = ByteArray(MAPPED_ZERO_BYTES) + ByteArray(2) { BYTE_MASK.toByte() }
private val MAPPED_PREFIX_BITS = MAPPED_PREFIX.size * BITS_PER_BYTE

/** A 32-bit IPv4 or 128-bit IPv6 address. IPv4-mapped IPv6 (`::ffff:a.b.c.d`) is held as its IPv4 address. */
internal class IpAddress private constructor(
    val bytes: ByteArray,
) {
    companion object {
        /** Parses a bare IPv4 or IPv6 address, or returns null. */
        fun parse(text: String): IpAddress? = parseRaw(text)?.let { IpAddress(unmapped(it)) }

        /** Parses without folding IPv4-mapped IPv6 into IPv4, so a range's prefix length still lines up. */
        fun parseRaw(text: String): ByteArray? = if (':' in text) parseV6(text) else parseV4(text)

        fun unmapped(bytes: ByteArray): ByteArray =
            if (isMapped(bytes)) bytes.copyOfRange(MAPPED_PREFIX.size, IPV6_BYTES) else bytes

        fun isMapped(bytes: ByteArray): Boolean =
            bytes.size == IPV6_BYTES && bytes.copyOfRange(0, MAPPED_PREFIX.size).contentEquals(MAPPED_PREFIX)

        private fun parseV4(text: String): ByteArray? {
            val parts = text.split('.')
            if (parts.size != IPV4_BYTES) return null
            val octets =
                parts.map { part ->
                    if (part.isEmpty() || part.length > MAX_OCTET_DIGITS || !part.all(Char::isDigit)) return null
                    part.toInt().takeIf { it <= MAX_OCTET } ?: return null
                }
            return ByteArray(IPV4_BYTES) { octets[it].toByte() }
        }

        private fun parseV6(text: String): ByteArray? {
            val halves = text.split("::")
            if (halves.size > 2) return null
            val head = bytesOf(halves[0]) ?: return null
            if (halves.size == 1) return head.takeIf { it.size == IPV6_BYTES }?.toByteArray()
            val tail = bytesOf(halves[1]) ?: return null
            // "::" stands for at least one all-zero group.
            val missing = IPV6_BYTES - head.size - tail.size
            if (missing < 2) return null
            return (head + List(missing) { 0.toByte() } + tail).toByteArray()
        }

        /** The bytes of colon-separated 16-bit groups; a dotted IPv4 tail gives its four. Empty text is none. */
        private fun bytesOf(text: String): List<Byte>? {
            if (text.isEmpty()) return emptyList()
            val parts = text.split(':')
            return parts.flatMapIndexed { index, part ->
                if (index == parts.lastIndex && '.' in part) {
                    (parseV4(part) ?: return null).toList()
                } else {
                    if (part.isEmpty() || part.length > MAX_GROUP_DIGITS) return null
                    val group = part.toIntOrNull(HEX_RADIX) ?: return null
                    listOf((group ushr BITS_PER_BYTE).toByte(), (group and BYTE_MASK).toByte())
                }
            }
        }
    }
}

/** An address block: [prefixLength] leading bits of [network]. A bare address is a single host. */
internal class IpRange private constructor(
    private val network: ByteArray,
    private val prefixLength: Int,
) {
    operator fun contains(address: IpAddress): Boolean {
        val bytes = address.bytes
        if (bytes.size != network.size) return false
        val whole = prefixLength / BITS_PER_BYTE
        if ((0 until whole).any { bytes[it] != network[it] }) return false
        val spare = prefixLength % BITS_PER_BYTE
        if (spare == 0) return true
        val mask = BYTE_MASK shl BITS_PER_BYTE - spare and BYTE_MASK
        return bytes[whole].toInt() and mask == network[whole].toInt() and mask
    }

    companion object {
        /** Parses `address` or `address/prefix`, or returns null. */
        fun parse(text: String): IpRange? {
            val raw = IpAddress.parseRaw(text.substringBefore('/')) ?: return null
            val maxBits = raw.size * BITS_PER_BYTE
            val bits =
                if ('/' in text) {
                    val suffix = text.substringAfter('/')
                    if (suffix.isEmpty() || suffix.length > MAX_PREFIX_DIGITS || !suffix.all(Char::isDigit)) return null
                    suffix.toInt().takeIf { it <= maxBits } ?: return null
                } else {
                    maxBits
                }
            // Peers are compared as IPv4 once unmapped, so a mapped range is too, when its prefix covers the mapping.
            return if (IpAddress.isMapped(raw) && bits >= MAPPED_PREFIX_BITS) {
                IpRange(IpAddress.unmapped(raw), bits - MAPPED_PREFIX_BITS)
            } else {
                IpRange(raw, bits)
            }
        }
    }
}
