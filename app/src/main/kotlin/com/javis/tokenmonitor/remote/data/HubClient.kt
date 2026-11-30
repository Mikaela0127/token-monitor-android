package com.javis.tokenmonitor.remote.data

import com.javis.tokenmonitor.remote.core.CredentialPolicy
import com.javis.tokenmonitor.remote.core.HubOutcome
import com.javis.tokenmonitor.remote.core.SseBuffer
import com.javis.tokenmonitor.remote.core.classifySse
import com.javis.tokenmonitor.remote.core.classifyStatsResponse
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** Raised instead of sending the credential where [CredentialPolicy] does not allow it. */
class CredentialRefusedException(url: String) : IOException("credential not sent to $url")

/** Parses once with OkHttp and checks that same parse, so check and request agree. */
private fun checkedUrl(method: String, url: String, credential: Boolean): HttpUrl {
    val parsed = url.toHttpUrlOrNull() ?: throw IOException("invalid url")
    if (credential) {
        val allowed = parsed.username.isEmpty() && parsed.password.isEmpty() &&
            CredentialPolicy.mayCarryCredential(method, parsed.scheme, parsed.host, parsed.pathSegments)
        if (!allowed) throw CredentialRefusedException(parsed.redact())
    }
    return parsed
}

/**
 * Runs once the connection is open and before the request is written. A request that
 * carries the credential over plain http goes out only if the connection reached a
 * local-network address directly (no proxy): the host-name rules in [CredentialPolicy]
 * trust DNS, this checks where the bytes actually go. OkHttp does not move on to the
 * host's next address after this refuses one, hence [LocalFirstDns].
 */
private object LocalAddressGuard : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.isHttps && request.header("Authorization") != null) {
            val route = chain.connection()?.route()
            val address = route?.socketAddress?.address
            val direct = route?.proxy?.type() == Proxy.Type.DIRECT
            if (!direct || address == null || !CredentialPolicy.isLocalAddress(address.address)) {
                throw CredentialRefusedException(request.url.redact())
            }
        }
        return chain.proceed(request)
    }
}

/**
 * System DNS with local-network addresses first. A LAN name on a dual-stack network often
 * resolves to a global IPv6 address before its private IPv4 one; OkHttp connects in order,
 * so without this a plain-http hub would be refused by [LocalAddressGuard] although it is
 * reachable locally. Order only: nothing is dropped, so https to public hosts is unchanged.
 */
private object LocalFirstDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        Dns.SYSTEM.lookup(hostname).sortedByDescending { CredentialPolicy.isLocalAddress(it.address) }
}

class HubClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(LocalFirstDns)
        .addNetworkInterceptor(LocalAddressGuard)
        .build()

    /** Shorter timeouts for probing LAN candidates before the last known address answers. */
    private val quickHttp = http.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val streamHttp = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(LocalFirstDns)
        .addNetworkInterceptor(LocalAddressGuard)
        .build()

    @Volatile
    private var streamCall: Call? = null

    data class Raw(val status: Int, val body: String)

    fun get(url: String, secret: String?): Raw = execute(http, url, "GET", null, secret)

    /** Same as [get], but fails fast; used when walking LAN candidates. */
    fun getQuick(url: String, secret: String?): Raw = execute(quickHttp, url, "GET", null, secret)

    fun postJson(url: String, body: String, secret: String? = null): Raw =
        execute(quickHttp, url, "POST", body, secret)

    private fun execute(
        client: OkHttpClient,
        url: String,
        method: String,
        body: String?,
        secret: String?
    ): Raw {
        val builder = Request.Builder()
            .url(checkedUrl(method, url, !secret.isNullOrEmpty()))
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
        if (!secret.isNullOrEmpty()) builder.header("Authorization", "Bearer $secret")
        when (method) {
            "POST" -> builder.post((body.orEmpty()).toRequestBody(JSON_MEDIA_TYPE))
            else -> builder.get()
        }
        client.newCall(builder.build()).execute().use { response ->
            return Raw(response.code, response.body?.string().orEmpty())
        }
    }

    fun cancelStream() {
        streamCall?.cancel()
    }

    fun stream(url: String, secret: String, onEvent: (HubOutcome) -> Unit) {
        val request = Request.Builder()
            .url(checkedUrl("GET", url, credential = true))
            .header("Accept", "text/event-stream")
            .header("Authorization", "Bearer $secret")
            .header("x-token-monitor-stream", "2")
            .header("Cache-Control", "no-cache")
            .header("User-Agent", USER_AGENT)
            .build()
        val call = streamHttp.newCall(request)
        streamCall = call
        call.execute().use { response ->
            if (!response.isSuccessful) {
                onEvent(classifyStatsResponse(response.code, response.body?.string().orEmpty()))
                return
            }
            val source = response.body?.source() ?: return
            val buffer = SseBuffer()
            while (!call.isCanceled() && !source.exhausted()) {
                val line = source.readUtf8Line() ?: break
                buffer.append(line + "\n").forEach { event ->
                    classifySse(event.event, event.data)?.let(onEvent)
                }
            }
        }
    }

    private companion object {
        const val USER_AGENT = "TokenMonitorRemote/0.1"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
