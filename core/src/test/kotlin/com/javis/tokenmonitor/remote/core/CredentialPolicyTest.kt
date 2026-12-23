package com.javis.tokenmonitor.remote.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialPolicyTest {
    // Mirrors what HubClient passes from OkHttp's HttpUrl.
    private fun CredentialPolicy.mayCarryCredential(method: String, url: String): Boolean {
        val uri = java.net.URI(url)
        val segments = uri.path.orEmpty().split('/').drop(1)
        return mayCarryCredential(method, uri.scheme, uri.host.orEmpty().removePrefix("[").removeSuffix("]"), segments)
    }

    @Test
    fun readEndpointsOverHttpsCarryTheCredential() {
        assertTrue(CredentialPolicy.mayCarryCredential("GET", "https://hub.example.com/api/stats"))
        assertTrue(CredentialPolicy.mayCarryCredential("GET", "https://hub.example.com/api/stats/stream"))
        assertTrue(CredentialPolicy.mayCarryCredential("GET", "https://hub.example.com/api/history"))
        assertTrue(CredentialPolicy.mayCarryCredential("GET", "https://example.com/tm/api/stats"))
    }

    @Test
    fun writesAndOtherPathsNeverCarryIt() {
        assertFalse(CredentialPolicy.mayCarryCredential("POST", "https://hub.example.com/api/stats"))
        assertFalse(CredentialPolicy.mayCarryCredential("POST", "https://hub.example.com/api/ingest"))
        assertFalse(CredentialPolicy.mayCarryCredential("PUT", "https://hub.example.com/api/subscriptions"))
        assertFalse(CredentialPolicy.mayCarryCredential("DELETE", "https://hub.example.com/api/devices/x"))
        assertFalse(CredentialPolicy.mayCarryCredential("GET", "https://hub.example.com/api/devices"))
        assertFalse(CredentialPolicy.mayCarryCredential("GET", "https://hub.example.com/api/subscriptions"))
        assertFalse(CredentialPolicy.mayCarryCredential("GET", "https://hub.example.com/"))
        // Decoded '?' or '#' inside a segment: a decoding proxy could truncate the path.
        assertFalse(CredentialPolicy.mayCarryCredential("GET", "https", "hub.example.com", listOf("api", "devices?x=", "api", "stats")))
        assertFalse(CredentialPolicy.mayCarryCredential("GET", "https", "hub.example.com", listOf("api", "devices#", "api", "stats")))
    }

    @Test
    fun plainHttpOnlyToLocalHosts() {
        assertFalse(CredentialPolicy.mayCarryCredential("GET", "http://hub.example.com/api/stats"))
        assertFalse(CredentialPolicy.mayCarryCredential("GET", "http://203.0.113.7:17321/api/stats"))
        assertTrue(CredentialPolicy.mayCarryCredential("GET", "http://192.168.1.5:17321/api/stats"))
        assertTrue(CredentialPolicy.mayCarryCredential("GET", "http://10.0.0.2:17321/api/stats"))
        assertTrue(CredentialPolicy.mayCarryCredential("GET", "http://172.20.1.1:17321/api/stats"))
        assertTrue(CredentialPolicy.mayCarryCredential("GET", "http://100.101.102.103:17321/api/stats"))
        assertTrue(CredentialPolicy.mayCarryCredential("GET", "http://studio-mac.local:17321/api/stats"))
        assertTrue(CredentialPolicy.mayCarryCredential("GET", "http://[fd00::1]:17321/api/stats"))
        assertFalse(CredentialPolicy.mayCarryCredential("GET", "ftp://192.168.1.5/api/stats"))
    }

    @Test
    fun localHostDetection() {
        assertTrue(CredentialPolicy.isLocalHost("localhost"))
        assertTrue(CredentialPolicy.isLocalHost("127.0.0.1"))
        assertTrue(CredentialPolicy.isLocalHost("[::1]"))
        assertTrue(CredentialPolicy.isLocalHost("fe80::1"))
        assertTrue(CredentialPolicy.isLocalHost("box.home.arpa"))
        assertTrue(CredentialPolicy.isLocalHost("mac.tail1234.ts.net"))
        assertFalse(CredentialPolicy.isLocalHost("172.32.0.1"))
        assertFalse(CredentialPolicy.isLocalHost("100.128.0.1"))
        assertFalse(CredentialPolicy.isLocalHost("192.168.1"))
        assertFalse(CredentialPolicy.isLocalHost("local.example.com"))
        assertFalse(CredentialPolicy.isLocalHost("2001:db8::1"))
        assertFalse(CredentialPolicy.isLocalHost(""))
        // Numeric forms the resolver would turn into a public address.
        assertFalse(CredentialPolicy.isLocalHost("0x08080808"))
        assertFalse(CredentialPolicy.isLocalHost("0x7f000001"))
        assertFalse(CredentialPolicy.isLocalHost("0x08.8.8.8"))
        assertFalse(CredentialPolicy.isLocalHost("134744072"))
        assertFalse(CredentialPolicy.isLocalHost("-400::1"))
        assertTrue(CredentialPolicy.isLocalHost("nas"))
    }

    @Test
    fun singleLabelWithTrailingDotIsNotLocal() {
        // "nas." is fully qualified: it skips the search domains and goes to public DNS.
        assertFalse(CredentialPolicy.isLocalHost("nas."))
        assertFalse(CredentialPolicy.isLocalHost("ai."))
        assertFalse(CredentialPolicy.isLocalHost("localhost."))
        assertFalse(CredentialPolicy.mayCarryCredential("GET", "http", "nas.", listOf("api", "stats")))
        // An address with a trailing dot is not a literal: the resolver looks it up as a name.
        assertFalse(CredentialPolicy.isLocalHost("192.168.1.1."))
        assertFalse(CredentialPolicy.isLocalHost("127.0.0.1."))
        assertFalse(CredentialPolicy.isLocalHost("::1."))
        assertFalse(CredentialPolicy.isLocalHost("[fd00::1.]"))
        // A trailing dot after a multi-label local name is still accepted.
        assertTrue(CredentialPolicy.isLocalHost("studio-mac.local."))
        assertTrue(CredentialPolicy.isLocalHost("box.localhost."))
    }

    @Test
    fun pathSegmentsMustBePrintableAscii() {
        fun carries(vararg segments: String) =
            CredentialPolicy.mayCarryCredential("GET", "https", "hub.example.com", segments.toList())
        assertTrue(carries("tm-1_x~", "api", "stats"))
        // Look-alikes a normalizing proxy could turn into "?" or "/".
        assertFalse(carries("api\uFF1Fx", "api", "stats"))
        assertFalse(carries("a\uFF0Fb", "api", "stats"))
        assertFalse(carries("caf\u00E9", "api", "stats"))
        assertFalse(carries("a b", "api", "stats"))
        assertFalse(carries("a\u0000b", "api", "stats"))
        assertFalse(carries("a\u007Fb", "api", "stats"))
        assertFalse(carries("a\u0085b", "api", "stats"))
    }

    @Test
    fun connectedAddressCheck() {
        fun local(host: String) = CredentialPolicy.isLocalAddress(java.net.InetAddress.getByName(host).address)
        assertTrue(local("192.168.1.5"))
        assertTrue(local("10.1.2.3"))
        assertTrue(local("100.100.1.1"))
        assertTrue(local("127.0.0.1"))
        assertTrue(local("::1"))
        assertTrue(local("fd7a:115c:a1e0::1"))
        assertTrue(local("fe80::1"))
        assertFalse(local("8.8.8.8"))
        assertFalse(local("172.32.0.1"))
        assertFalse(local("100.128.0.1"))
        assertFalse(local("2001:db8::1"))
        assertFalse(local("::"))
        assertFalse(CredentialPolicy.isLocalAddress(ByteArray(0)))
    }
}
