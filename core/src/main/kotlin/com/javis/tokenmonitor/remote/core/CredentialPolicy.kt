package com.javis.tokenmonitor.remote.core

/**
 * Where the hub credential may go. The manual shared secret also allows writes on the
 * hub, so the app keeps itself strictly read-only and narrow on the wire:
 *
 * - only `GET` requests to the read endpoints carry it (never a write, never another
 *   path, even through a future bug);
 * - only over https, or plain http to a host on the local network (a LAN Node hub
 *   usually has no TLS), so it never crosses the internet in clear text.
 *
 * The HTTP client checks the URL exactly as it sends it (scheme, canonical host and
 * decoded path segments from OkHttp's parser), so the check and the request cannot
 * read the same string differently.
 */
object CredentialPolicy {
    /** Read endpoints as trailing path segments (the base URL may carry a path prefix). */
    private val READ_ENDPOINTS = listOf(
        listOf("api", "stats"),
        listOf("api", "stats", "stream"),
        listOf("api", "history"),
        listOf("api", "link")
    )

    /** Host-name suffixes that only resolve on a local or private (WireGuard) network. */
    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain", ".ts.net")

    /**
     * [pathSegments] are decoded, as OkHttp's `HttpUrl.pathSegments` gives them; a
     * trailing empty segment (from a trailing slash) is ignored.
     */
    fun mayCarryCredential(method: String, scheme: String, host: String, pathSegments: List<String>): Boolean {
        if (method != "GET") return false
        val segments = if (pathSegments.lastOrNull() == "") pathSegments.dropLast(1) else pathSegments
        // Anything that could be read as another path by a proxy or the hub is refused:
        // empty and dot segments, encoded separators or query/fragment marks, which a
        // decoding proxy would turn into a different path, and anything outside printable
        // ASCII without space (0x21-0x7E): control characters and look-alikes such as a
        // fullwidth "？" or "／" that a normalizing proxy could turn into a separator.
        if (segments.any { it.isEmpty() || it == "." || it == ".." || it.any { c -> c !in '\u0021'..'\u007e' || c in "/\\;%?#" } }) {
            return false
        }
        if (READ_ENDPOINTS.none { endpoint -> segments.size >= endpoint.size && segments.takeLast(endpoint.size) == endpoint }) {
            return false
        }
        return transportAllowed(scheme, host)
    }

    /** True for https, or http to a local-network host. */
    fun transportAllowed(scheme: String, host: String): Boolean = when (scheme.lowercase()) {
        "https" -> host.isNotEmpty()
        "http" -> isLocalHost(host)
        else -> false
    }

    fun isLocalHost(rawHost: String): Boolean {
        var host = rawHost.lowercase().removePrefix("[").removeSuffix("]")
        // One trailing dot is a fully qualified name; more is malformed.
        val hadTrailingDot = host.endsWith(".")
        host = host.removeSuffix(".")
        if (host.isEmpty() || host.endsWith(".")) return false
        // An address with a trailing dot ("192.168.1.1.") is not a literal: the resolver
        // looks it up as a name.
        if (':' in host) return !hadTrailingDot && isLocalIpv6(host)
        val ipv4 = ipv4(host)
        if (ipv4 != null) return !hadTrailingDot && isLocalIpv4(ipv4.first, ipv4.second)
        // A name made only of digits and dots that is not a valid dotted quad (octal,
        // shorthand, decimal forms) is refused rather than guessed at.
        if (host.all { it.isDigit() || it == '.' }) return false
        // The resolver also reads hex numbers ("0x08080808" is 8.8.8.8), whole or per part.
        if (host.split('.').any { it.startsWith("0x") }) return false
        // A single label with a trailing dot ("nas.", "ai.", "localhost.") is a fully
        // qualified top-level name: it skips the search domains and goes to public DNS,
        // where some top-level domains answer.
        if (hadTrailingDot && '.' !in host) return false
        if (host == "localhost" || host.endsWith(".localhost")) return true
        // A single-label name (http://nas:17321) only resolves through the local network.
        if ('.' !in host) return host.all { it.isLetterOrDigit() || it == '-' }
        return LOCAL_SUFFIXES.any { suffix -> host.endsWith(suffix) && host.length > suffix.length }
    }

    /**
     * The same ranges for the address a plain-http connection actually reached
     * ([address] is `InetAddress.address`: 4 or 16 bytes). Host-name rules alone trust
     * DNS; this closes rebinding, search-domain expansion and public names under a
     * "local" suffix.
     */
    fun isLocalAddress(address: ByteArray): Boolean {
        val b = address.map { it.toInt() and 0xff }
        return when (b.size) {
            4 -> isLocalIpv4(b[0], b[1])
            16 -> {
                val loopback = b.subList(0, 15).all { it == 0 } && b[15] == 1
                loopback || (b[0] and 0xfe) == 0xfc || (b[0] == 0xfe && (b[1] and 0xc0) == 0x80)
            }
            else -> false
        }
    }

    private fun isLocalIpv4(a: Int, b: Int): Boolean =
        a == 10 || a == 127 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254) ||
            // 100.64.0.0/10: carrier-grade NAT, also Tailscale's address range.
            (a == 100 && b in 64..127)

    /** Loopback, link-local (fe80::/10) and unique-local (fc00::/7) literals only. */
    private fun isLocalIpv6(host: String): Boolean {
        val address = host.substringBefore('%') // zone id, e.g. fe80::1%wlan0
        if (address == "::1") return true
        val first = address.substringBefore(':')
        if (first.isEmpty() || first.length > 4) return false // "::…" (incl. ::ffff:a.b.c.d) is not local
        if (!first.all { it in '0'..'9' || it in 'a'..'f' }) return false
        val value = first.toInt(16)
        return (value and 0xfe00) == 0xfc00 || (value and 0xffc0) == 0xfe80
    }

    /** The first two octets of a strict dotted-decimal IPv4 literal (no leading zeros). */
    private fun ipv4(host: String): Pair<Int, Int>? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val octets = parts.map { part ->
            if (part.isEmpty() || part.length > 3 || !part.all(Char::isDigit)) return null
            if (part.length > 1 && part[0] == '0') return null
            part.toInt().takeIf { it in 0..255 } ?: return null
        }
        return octets[0] to octets[1]
    }
}
