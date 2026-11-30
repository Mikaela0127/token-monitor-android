package com.javis.tokenmonitor.remote.data

import android.content.Context
import android.os.Build
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import com.javis.tokenmonitor.remote.core.DiscoveredHub
import com.javis.tokenmonitor.remote.core.discoveryFromService
import com.javis.tokenmonitor.remote.core.hubIdFromInstanceName
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executor

/**
 * DNS-SD browser for `_tokenmonitor._tcp` hubs.
 *
 * Owns the [NsdManager] registration and the Wi-Fi multicast lock for as long as discovery runs.
 * [discoverOnce] is the bounded background variant: it never leaves the lock held (unless another
 * caller already owns a running discovery). Resolves are serialized because a concurrent
 * `resolveService` call fails with `FAILURE_ALREADY_ACTIVE`. On API 34+ a resolve is a
 * short-lived `ServiceInfoCallback` registration instead of the deprecated `resolveService`, kept
 * under the same one-at-a-time token and timeout.
 */
class LanDiscovery(context: Context) {
    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? = appContext.getSystemService(NsdManager::class.java)
    private val multicastLock: WifiManager.MulticastLock? = try {
        appContext.getSystemService(WifiManager::class.java)
            ?.createMulticastLock(LOCK_TAG)
            ?.apply { setReferenceCounted(false) }
    } catch (error: Exception) {
        Log.w(TAG, "multicast lock unavailable", error)
        null
    }

    private val _hubs = MutableStateFlow<List<DiscoveredHub>>(emptyList())
    val hubs: StateFlow<List<DiscoveredHub>> = _hubs.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Runs API 34+ service info callbacks inline on NsdManager's own callback thread, where the
     * DiscoveryListener and the legacy ResolveListener callbacks already arrive.
     */
    private val callbackExecutor = Executor(Runnable::run)
    private val lock = Any()
    private val discovered = LinkedHashMap<String, DiscoveredHub>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    /** The in-flight resolve's token, or 0 when none is in flight. */
    private var resolveToken = 0L
    /** Never reset, so a late callback or timeout of an earlier resolve can never match. */
    private var lastResolveToken = 0L
    private var resolveTimeout: Runnable? = null
    /** API 34+: the service info callback of the in-flight resolve, owned by [resolveToken]. */
    private var resolveInfoCallback: NsdManager.ServiceInfoCallback? = null
    private var listener: NsdManager.DiscoveryListener? = null

    @Volatile
    private var onHubDiscovered: ((DiscoveredHub) -> Unit)? = null

    fun setOnHubDiscovered(callback: ((DiscoveredHub) -> Unit)?) {
        onHubDiscovered = callback
    }

    /** The freshest mDNS view of [hubId], or null when it was not seen in the last 120 s. */
    fun hubFor(hubId: String, now: Long = System.currentTimeMillis()): DiscoveredHub? =
        synchronized(lock) { discovered[hubId]?.takeIf { now - it.lastSeenAt <= EXPIRY_MS } }

    fun snapshot(now: Long = System.currentTimeMillis()): List<DiscoveredHub> = synchronized(lock) {
        pruneLocked(now)
        publishLocked()
        _hubs.value
    }

    /** Starts browsing. Returns true when this call registered a new discovery. */
    fun start(): Boolean {
        val nsd = nsdManager ?: return false
        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!isCurrent(this)) return
                enqueueResolve(serviceInfo, this)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                if (!isCurrent(this)) return
                removeService(serviceInfo.serviceName.orEmpty())
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "start failed: $errorCode")
                if (!isCurrent(this)) return
                clearRegistered(forceRelease = true)
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "stop failed: $errorCode")
                if (!isCurrent(this)) return
                clearRegistered(forceRelease = true)
            }
        }
        synchronized(lock) {
            if (listener != null) return false
            listener = discoveryListener
        }
        return try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            acquireMulticastLock()
            _running.value = true
            true
        } catch (error: Exception) {
            Log.w(TAG, "discoverServices failed", error)
            synchronized(lock) { if (listener === discoveryListener) listener = null }
            releaseMulticastLock()
            _running.value = false
            false
        }
    }

    /** Stops browsing and releases the multicast lock. Safe to call when not running. */
    fun stop() {
        val current = clearRegistered(forceRelease = true)
        if (current != null) {
            try {
                nsdManager?.stopServiceDiscovery(current)
            } catch (error: Exception) {
                Log.w(TAG, "stopServiceDiscovery failed", error)
            }
        }
    }

    /**
     * One-shot discovery for the WorkManager refresh: browses for [timeoutMs] and then releases the
     * NSD registration and multicast lock. When discovery is already running this waits for the
     * caller-owned browser instead of restarting it.
     */
    suspend fun discoverOnce(timeoutMs: Long): List<DiscoveredHub> {
        val owned = start()
        try {
            if (timeoutMs > 0) delay(timeoutMs)
        } finally {
            if (owned) stop()
        }
        return snapshot()
    }

    private fun enqueueResolve(info: NsdServiceInfo, source: NsdManager.DiscoveryListener) {
        val begin = synchronized(lock) {
            if (listener !== source) return
            resolveQueue.addLast(info)
            if (resolving) {
                false
            } else {
                resolving = true
                true
            }
        }
        if (begin) resolveNext(source)
    }

    private fun resolveNext(source: NsdManager.DiscoveryListener) {
        val nsd = nsdManager ?: run {
            synchronized(lock) { resolving = false }
            return
        }
        var token = 0L
        val next = synchronized(lock) {
            // A stale source must not touch `resolving`: clearRegistered already reset it, and it
            // may now belong to a newer discovery session.
            if (listener !== source) return
            val info = resolveQueue.removeFirstOrNull() ?: run {
                resolving = false
                return
            }
            lastResolveToken += 1
            resolveToken = lastResolveToken
            token = resolveToken
            info
        }
        val timeout = Runnable {
            Log.w(TAG, "resolve timed out for ${logName(next.serviceName)}")
            finishResolve(source, token)
        }
        val scheduled = synchronized(lock) {
            if (listener !== source) {
                false
            } else {
                resolveTimeout = timeout
                true
            }
        }
        if (!scheduled) {
            finishResolve(source, token)
            return
        }
        mainHandler.postDelayed(timeout, RESOLVE_TIMEOUT_MS)
        if (Build.VERSION.SDK_INT >= 34) {
            resolveWithInfoCallback(nsd, next, source, token)
        } else {
            resolveLegacy(nsd, next, source, token)
        }
    }

    /** API 26-33: the one-shot `resolveService`. */
    @Suppress("DEPRECATION")
    private fun resolveLegacy(
        nsd: NsdManager,
        next: NsdServiceInfo,
        source: NsdManager.DiscoveryListener,
        token: Long
    ) {
        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.d(TAG, "resolve failed for ${logName(serviceInfo.serviceName)}: $errorCode")
                finishResolve(source, token)
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                handleResolved(serviceInfo, source)
                finishResolve(source, token)
            }
        }
        try {
            nsd.resolveService(next, resolveListener)
        } catch (error: Exception) {
            Log.w(TAG, "resolveService failed", error)
            finishResolve(source, token)
        }
    }

    /**
     * API 34+: registers a [NsdManager.ServiceInfoCallback] for [next]. It stays registered until
     * [finishResolve] for [token] runs (first usable update, registration failure, loss, timeout)
     * or discovery is cleared; whichever takes it out of [resolveInfoCallback] unregisters it.
     */
    @RequiresApi(34)
    private fun resolveWithInfoCallback(
        nsd: NsdManager,
        next: NsdServiceInfo,
        source: NsdManager.DiscoveryListener,
        token: Long
    ) {
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                Log.d(TAG, "resolve failed for ${logName(next.serviceName)}: $errorCode")
                finishResolve(source, token)
            }

            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                // Updates can arrive before the address records; wait (bounded by the timeout)
                // for one that can actually be connected to.
                if (serviceInfo.port <= 0 || resolvedHost(serviceInfo).isEmpty()) return
                // Unregistering is asynchronous; ignore updates for a resolve that has finished.
                if (!isResolving(token)) return
                handleResolved(serviceInfo, source)
                finishResolve(source, token)
            }

            override fun onServiceLost() {
                Log.d(TAG, "resolve lost for ${logName(next.serviceName)}")
                finishResolve(source, token)
            }

            override fun onServiceInfoCallbackUnregistered() = Unit
        }
        // Publish ownership before registering: callbacks may arrive on another thread before
        // registerServiceInfoCallback returns, and finishResolve must find the callback to remove.
        val owned = synchronized(lock) {
            if (resolveToken != token) {
                false
            } else {
                resolveInfoCallback = callback
                true
            }
        }
        if (!owned) return
        try {
            nsd.registerServiceInfoCallback(next, callbackExecutor, callback)
        } catch (error: Exception) {
            Log.w(TAG, "registerServiceInfoCallback failed", error)
            // finishResolve takes the callback out and unregisters it, in case registration got
            // far enough to add it before throwing (an unregistered callback is ignored).
            finishResolve(source, token)
            return
        }
        // If the resolve already finished (or discovery was cleared) while registering, its
        // unregister may have run before the registration existed; make sure none is left behind.
        val stillOwned = synchronized(lock) { resolveInfoCallback === callback }
        if (!stillOwned) unregisterInfoCallback(callback)
    }

    @RequiresApi(34)
    private fun unregisterInfoCallback(callback: NsdManager.ServiceInfoCallback) {
        try {
            nsdManager?.unregisterServiceInfoCallback(callback)
        } catch (error: IllegalArgumentException) {
            // Not (or no longer) registered, e.g. after a registration failure.
            Log.d(TAG, "service info callback was not registered")
        } catch (error: Exception) {
            Log.w(TAG, "unregisterServiceInfoCallback failed", error)
        }
    }

    private fun releaseInfoCallback(callback: NsdManager.ServiceInfoCallback?) {
        if (callback != null && Build.VERSION.SDK_INT >= 34) unregisterInfoCallback(callback)
    }

    private fun isResolving(token: Long): Boolean = synchronized(lock) { resolveToken == token }

    /**
     * A resolve callback can be lost (known NsdManager behaviour); the timeout and the callback
     * both end up here, and the token makes the second call a no-op instead of starting a
     * concurrent resolve that would fail with FAILURE_ALREADY_ACTIVE.
     *
     * `resolving` stays true while the callback is unregistered and the next resolve starts, so
     * [enqueueResolve] cannot start a second resolve in that gap; [resolveNext] clears it when
     * the queue is empty.
     */
    private fun finishResolve(source: NsdManager.DiscoveryListener, token: Long) {
        var timeout: Runnable? = null
        var infoCallback: NsdManager.ServiceInfoCallback? = null
        var current = false
        synchronized(lock) {
            if (resolveToken != token) return
            resolveToken = 0
            current = listener === source
            resolving = current
            timeout = resolveTimeout
            resolveTimeout = null
            infoCallback = resolveInfoCallback
            resolveInfoCallback = null
        }
        timeout?.let(mainHandler::removeCallbacks)
        releaseInfoCallback(infoCallback)
        if (!current) return
        resolveNext(source)
    }

    private fun handleResolved(info: NsdServiceInfo, source: NsdManager.DiscoveryListener) {
        val attributes = try {
            info.attributes.orEmpty().mapValues { (_, bytes) ->
                String(bytes, StandardCharsets.UTF_8)
            }
        } catch (error: Exception) {
            Log.d(TAG, "unreadable TXT record", error)
            emptyMap<String, String>()
        }
        val now = System.currentTimeMillis()
        val hub = discoveryFromService(
            serviceName = info.serviceName.orEmpty(),
            host = resolvedHost(info),
            port = info.port,
            attributes = attributes,
            lastSeenAt = now
        ) ?: return
        var notify: DiscoveredHub? = null
        synchronized(lock) {
            if (listener !== source) return
            val previous = discovered[hub.hubId]
            discovered[hub.hubId] = hub
            pruneLocked(now)
            publishLocked()
            val changed = previous == null ||
                previous.host != hub.host ||
                previous.port != hub.port ||
                previous.addresses != hub.addresses
            if (changed) notify = hub
        }
        notify?.let { onHubDiscovered?.invoke(it) }
    }

    /** Service names come from the network: keep control characters out of logcat. */
    private fun logName(name: String?): String =
        name.orEmpty().replace(CONTROL_CHARS, "?").take(LOG_NAME_MAX)

    /** API 34 deprecated `getHost()` in favour of `getHostAddresses()`; support both. */
    @Suppress("DEPRECATION")
    private fun resolvedHost(info: NsdServiceInfo): String {
        if (Build.VERSION.SDK_INT >= 34) {
            info.hostAddresses?.firstOrNull()?.hostAddress?.let { return it }
        }
        return info.host?.hostAddress.orEmpty()
    }

    private fun removeService(serviceName: String) {
        val hubId = hubIdFromInstanceName(serviceName) ?: return
        synchronized(lock) {
            if (discovered.remove(hubId) != null) publishLocked()
        }
    }

    private fun pruneLocked(now: Long) {
        val stale = discovered.filterValues { now - it.lastSeenAt > EXPIRY_MS }.keys
        stale.forEach(discovered::remove)
    }

    private fun publishLocked() {
        val values = discovered.values.sortedBy { it.hubName.lowercase() }
        if (values != _hubs.value) _hubs.value = values
    }

    private fun isCurrent(source: NsdManager.DiscoveryListener): Boolean =
        synchronized(lock) { listener === source }

    private fun clearRegistered(forceRelease: Boolean): NsdManager.DiscoveryListener? {
        var timeout: Runnable? = null
        var infoCallback: NsdManager.ServiceInfoCallback? = null
        val current = synchronized(lock) {
            val registered = listener
            listener = null
            resolveQueue.clear()
            resolving = false
            resolveToken = 0
            timeout = resolveTimeout
            resolveTimeout = null
            infoCallback = resolveInfoCallback
            resolveInfoCallback = null
            registered
        }
        timeout?.let(mainHandler::removeCallbacks)
        releaseInfoCallback(infoCallback)
        if (forceRelease) releaseMulticastLock()
        _running.value = false
        return current
    }

    private fun acquireMulticastLock() {
        val lock = multicastLock ?: return
        try {
            if (!lock.isHeld) lock.acquire()
        } catch (error: Exception) {
            Log.w(TAG, "multicast lock acquire failed", error)
        }
    }

    private fun releaseMulticastLock() {
        val lock = multicastLock ?: return
        try {
            if (lock.isHeld) lock.release()
        } catch (error: Exception) {
            Log.w(TAG, "multicast lock release failed", error)
        }
    }

    private companion object {
        const val TAG = "LanDiscovery"
        const val SERVICE_TYPE = "_tokenmonitor._tcp."
        const val LOCK_TAG = "tokenmonitor:mdns"
        const val EXPIRY_MS = 120_000L
        const val RESOLVE_TIMEOUT_MS = 5_000L
        const val LOG_NAME_MAX = 80
        val CONTROL_CHARS = Regex("\\p{Cntrl}")
    }
}
