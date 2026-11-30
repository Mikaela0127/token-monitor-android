package com.javis.tokenmonitor.remote.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import com.javis.tokenmonitor.remote.core.CredentialPolicy
import com.javis.tokenmonitor.remote.core.DayUsage
import com.javis.tokenmonitor.remote.core.DiscoveredHub
import com.javis.tokenmonitor.remote.core.HubFailure
import com.javis.tokenmonitor.remote.core.HubLinkBinding
import com.javis.tokenmonitor.remote.core.HubOutcome
import com.javis.tokenmonitor.remote.core.LimitLayout
import com.javis.tokenmonitor.remote.core.ReconnectBackoff
import com.javis.tokenmonitor.remote.core.SnapshotJson
import com.javis.tokenmonitor.remote.core.StatsParser
import com.javis.tokenmonitor.remote.core.StatsSnapshot
import com.javis.tokenmonitor.remote.core.overlayLiveToday
import com.javis.tokenmonitor.remote.core.SurfaceStamp
import com.javis.tokenmonitor.remote.core.classifyHealth
import com.javis.tokenmonitor.remote.core.classifyStatsResponse
import com.javis.tokenmonitor.remote.core.normalizeHubUrl
import com.javis.tokenmonitor.remote.core.reduceSnapshot
import com.javis.tokenmonitor.remote.core.surfaceStamp
import com.javis.tokenmonitor.remote.core.withLimitLayout
import com.javis.tokenmonitor.remote.island.FocusNotifications
import com.javis.tokenmonitor.remote.widget.WidgetUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

sealed class ConnectResult {
    data object Connected : ConnectResult()
    data object InvalidUrl : ConnectResult()
    data object MissingSecret : ConnectResult()

    /** Plain http to a host outside the local network: the secret would cross the internet in clear text. */
    data object InsecureUrl : ConnectResult()
    data class Rejected(val failure: HubFailure) : ConnectResult()
    data class StoreFailed(val message: String) : ConnectResult()
}

class HubRepository(
    private val appContext: Context,
    private val client: HubClient = HubClient(),
    private val secrets: SecureStore = SecureStore(appContext)
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val externalMutex = Mutex()
    private val connectMutex = Mutex()
    private val prefs = appContext.remoteDataStore

    private val linkStore = LinkStore(appContext, secrets)
    private val discovery = LanDiscovery(appContext)
    private val link = HubLink(
        context = appContext,
        client = client,
        store = linkStore,
        discovery = discovery,
        onNetworkChanged = { scope.launch { handleNetworkChanged() } },
        onBoundHubDiscovered = { scope.launch { restartStream() } }
    )

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready

    private val _snapshot = MutableStateFlow<StatsSnapshot?>(null)
    val snapshot: StateFlow<StatsSnapshot?> = _snapshot

    private val _failure = MutableStateFlow<HubFailure?>(null)
    val failure: StateFlow<HubFailure?> = _failure

    private val _hubUrl = MutableStateFlow("")
    val hubUrl: StateFlow<String> = _hubUrl

    private val _islandEnabled = MutableStateFlow(false)
    val islandEnabled: StateFlow<Boolean> = _islandEnabled

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    /** Which limit providers to show and their order; applies to the app and the island. */
    private val _limitLayout = MutableStateFlow(LimitLayout())
    val limitLayout: StateFlow<LimitLayout> = _limitLayout
    private val layoutSaveMutex = Mutex()

    @Volatile
    private var surfaceRefresh: Job? = null

    /** Non-null once this phone is paired to a Node hub. Legacy manual config leaves it null. */
    val linkBinding: StateFlow<HubLinkBinding?> = link.binding

    /** Hubs currently advertised on the LAN (used by the pairing UI). */
    val nearby: StateFlow<List<DiscoveredHub>> = link.nearby

    val discovering: StateFlow<Boolean> = link.discovering

    @Volatile
    private var foreground = false

    /**
     * Bumped whenever the app switches hub (connect, pair, unpair). A refresh or stream that
     * started before the switch drops its result instead of overwriting the new hub's state.
     * Every switch also restarts or stops the stream.
     */
    @Volatile
    private var hubEpoch = 0

    /** The manual hub and its secret, replaced together so readers never see a mixed pair. */
    @Volatile
    private var manual: HubConfig? = null

    @Volatile
    private var failureCount = 0

    @Volatile
    private var lastLinkRefreshAt = 0L

    private var persistedStamp: SurfaceStamp? = null
    private var publishedStamp: SurfaceStamp? = null
    private var islandVisible = false
    private val streamLock = Any()
    private var streamJob: Job? = null
    private var streamGeneration = 0
    private val historyLock = Any()
    private var historyJob: Job? = null
    @Volatile
    private var historyGeneration = 0
    @Volatile
    private var loadedHistoryRevision: String? = null
    @Volatile
    private var inflightHistoryRevision: String? = null

    init {
        scope.launch {
          try {
            val stored = readPrefs()
            // Under the connect lock, re-reading there: a connect that finished while this
            // load was starting must not be overwritten with the older state.
            connectMutex.withLock {
                val storedUrl = readPrefs()[RemoteKeys.hubUrl].orEmpty()
                // The secret store holds URL and secret as one committed pair, so it is the
                // source of truth; the preference is a display mirror that a crash between
                // the two writes can leave behind. A keystore failure means no saved hub.
                val bound = try {
                    secrets.bindUnboundSecret(storedUrl)
                    secrets.readBound()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                manual = bound?.let { (url, secret) -> HubConfig(url, secret) }
                val url = bound?.first ?: storedUrl
                _hubUrl.value = url
                if (url != storedUrl) {
                    try {
                        prefs.edit { it[RemoteKeys.hubUrl] = url }
                    } catch (_: IOException) {
                        // Display mirror only; the next start repairs it again.
                    }
                }
            }
            val fileSnapshot = SnapshotFile.read(appContext)
            val legacy = stored[RemoteKeys.snapshot]?.let(SnapshotJson::decode)
            val decoded = fileSnapshot ?: legacy
            if (fileSnapshot == null && decoded != null) SnapshotFile.write(appContext, decoded)
            if (stored.contains(RemoteKeys.snapshot)) {
                prefs.edit { it.remove(RemoteKeys.snapshot) }
            }
            mutex.withLock {
                if (_snapshot.value == null) _snapshot.value = decoded
            }
            externalMutex.withLock {
                if (persistedStamp == null) persistedStamp = decoded?.surfaceStamp()
            }
            _islandEnabled.value = stored[RemoteKeys.island] == true
            _limitLayout.value = LimitLayout.decode(
                stored[RemoteKeys.limitsHidden],
                stored[RemoteKeys.limitsOrder],
                stored[RemoteKeys.limitsWindowsShown],
                stored[RemoteKeys.limitsWindowsHidden]
            )
            failureCount = stored[RemoteKeys.failures] ?: 0
            link.load()
            link.startNetworkWatch()
          } finally {
            // Hub changes and refreshes wait for this; a failed load must not hang them.
            _ready.value = true
          }
            if (currentConfigs().isNotEmpty()) refresh()
        }
    }

    /** A damaged preferences file reads as empty, so the secret store and pairing still load. */
    private suspend fun readPrefs(): Preferences = try {
        prefs.data.first()
    } catch (_: IOException) {
        emptyPreferences()
    }

    fun setForeground(active: Boolean) {
        foreground = active
        link.setForeground(active)
        if (active) {
            startStream()
        } else {
            stopStream()
            scope.launch { publishCurrent(force = true) }
        }
    }

    /**
     * Runs a change of hub (connect, pair, unpair) one at a time. It first waits for the
     * initial load: that load takes [connectMutex] itself, and [refresh] (reached from
     * pairing) waits for it, so taking the lock before it finished could deadlock.
     */
    private suspend fun <T> hubChange(block: suspend () -> T): T {
        ready.first { it }
        return connectMutex.withLock { block() }
    }

    /** Connects are serialized, so two quick taps cannot interleave their saves. */
    suspend fun connect(rawUrl: String, secret: String?): ConnectResult = hubChange {
        connectLocked(rawUrl, secret)
    }

    private suspend fun connectLocked(rawUrl: String, secret: String?): ConnectResult {
        val url = normalizeHubUrl(rawUrl) ?: return ConnectResult.InvalidUrl
        // Same parser as the HTTP client, so this agrees with what would be sent.
        val parsed = url.toHttpUrlOrNull() ?: return ConnectResult.InvalidUrl
        if (!CredentialPolicy.transportAllowed(parsed.scheme, parsed.host)) return ConnectResult.InsecureUrl
        // A blank secret keeps the saved one only for the hub it was saved for; a new address
        // needs the secret typed again, so the saved secret never goes to another host.
        val effective = secret?.takeIf { it.isNotBlank() } ?: secrets.readFor(url)
        if (effective.isNullOrBlank()) return ConnectResult.MissingSecret
        val health = try {
            client.get("$url/api/health", null)
        } catch (_: IOException) {
            return ConnectResult.Rejected(HubFailure.Unreachable)
        }
        classifyHealth(health.status, health.body)?.let { return ConnectResult.Rejected(it) }
        val stats = try {
            client.get("$url/api/stats", effective)
        } catch (_: CredentialRefusedException) {
            return ConnectResult.InsecureUrl
        } catch (_: IOException) {
            return ConnectResult.Rejected(HubFailure.Unreachable)
        }
        val outcome = classifyStatsResponse(stats.status, stats.body)
        if (outcome is HubOutcome.Failure) return ConnectResult.Rejected(outcome.failure)
        return try {
            // The secret store binds secret and URL in one commit and is the source of
            // truth; the preference only mirrors the URL for display.
            if (!secrets.write(effective, url)) return ConnectResult.StoreFailed("keystore")
            manual = HubConfig(url, effective)
            // After the change: a refresh that read the old config cannot see the new epoch.
            hubEpoch += 1
            _hubUrl.value = url
            try {
                prefs.edit { it[RemoteKeys.hubUrl] = url }
            } catch (_: IOException) {
                // Display mirror only: on the next start the secret store wins.
            }
            apply(outcome, forceHistory = true, baseUrl = url)
            if (foreground) restartStream()
            ConnectResult.Connected
        } catch (error: Exception) {
            ConnectResult.StoreFailed(error.message ?: "keystore")
        }
    }

    suspend fun refresh(): HubFailure? {
        // A worker can start before the asynchronous load finishes; wait for the first config read.
        ready.first { it }
        // Read before the configs, so a switch in between is always noticed.
        val epoch = hubEpoch
        // A background refresh has no live mDNS browser: give discovery one bounded window, then
        // fall back to the persisted candidates. The multicast lock is released before we return.
        if (link.binding.value != null && !foreground) {
            link.discoverOnce(BACKGROUND_DISCOVERY_MS)
        }
        val configs = currentConfigs()
        if (configs.isEmpty()) {
            if (link.binding.value != null) {
                apply(HubOutcome.Failure(HubFailure.Unreachable))
                return HubFailure.Unreachable
            }
            return null
        }
        val linked = link.binding.value != null
        _refreshing.value = true
        try {
            var refused = 0
            for (config in configs) {
                val raw = try {
                    if (linked) {
                        client.getQuick("${config.baseUrl}/api/stats", config.credential)
                    } else {
                        client.get("${config.baseUrl}/api/stats", config.credential)
                    }
                } catch (_: CredentialRefusedException) {
                    // A plain-http address outside the local network: the secret is never
                    // sent there. Try the next candidate.
                    refused += 1
                    continue
                } catch (_: IOException) {
                    continue
                }
                val outcome = classifyStatsResponse(raw.status, raw.body)
                if (epoch != hubEpoch) return null // the hub changed meanwhile
                apply(outcome, forceHistory = true, baseUrl = config.baseUrl, epoch = epoch)
                return (outcome as? HubOutcome.Failure)?.failure
            }
            if (epoch != hubEpoch) return null
            // Say "insecure" rather than "unreachable" only when every candidate was refused.
            val failure = if (refused > 0 && refused == configs.size) HubFailure.Insecure else HubFailure.Unreachable
            apply(HubOutcome.Failure(failure), epoch = epoch)
            return failure
        } finally {
            _refreshing.value = false
        }
    }

    /**
     * Changes the limit layout. [transform] runs on the latest value atomically, so quick
     * successive taps each build on the previous one; the save then always writes the
     * newest layout, whichever write runs last.
     */
    fun updateLimitLayout(transform: (LimitLayout) -> LimitLayout) {
        var changed = false
        _limitLayout.update { current -> transform(current).also { changed = it != current } }
        if (!changed) return
        scope.launch {
            layoutSaveMutex.withLock {
                val latest = _limitLayout.value
                prefs.edit {
                    it[RemoteKeys.limitsHidden] = LimitLayout.encodeHidden(latest)
                    it[RemoteKeys.limitsOrder] = LimitLayout.encodeOrder(latest)
                    it[RemoteKeys.limitsWindowsShown] = LimitLayout.encodeWindowsShown(latest)
                    it[RemoteKeys.limitsWindowsHidden] = LimitLayout.encodeWindowsHidden(latest)
                }
            }
            // The island shows the top metered window, so a hidden provider must leave it now.
            externalMutex.withLock {
                val current = _snapshot.value
                if (islandVisible && current != null) {
                    FocusNotifications.publish(appContext, current.withLimitLayout(_limitLayout.value))
                }
            }
        }
    }

    /**
     * Redraws widgets and the island after the app language or theme changed. The system
     * applies the new configuration to this process asynchronously, so wait a moment
     * first; a newer change replaces a pending redraw.
     */
    fun refreshSurfaces() {
        surfaceRefresh?.cancel()
        surfaceRefresh = scope.launch {
            delay(DISPLAY_SETTLE_MS)
            WidgetUpdater.update(appContext)
            externalMutex.withLock {
                val current = _snapshot.value
                if (islandVisible && current != null) {
                    FocusNotifications.publish(appContext, current.withLimitLayout(_limitLayout.value))
                }
            }
        }
    }

    suspend fun setIslandEnabled(enabled: Boolean) {
        prefs.edit { it[RemoteKeys.island] = enabled }
        _islandEnabled.value = enabled
        val current = mutex.withLock { _snapshot.value }
        externalMutex.withLock {
            if (!enabled || current == null || failureCount >= 2) {
                if (islandVisible) FocusNotifications.cancel(appContext)
                islandVisible = false
                return
            }
            FocusNotifications.publish(appContext, current.withLimitLayout(_limitLayout.value))
            islandVisible = true
        }
    }

    // ---------------------------------------------------------------- pairing

    fun startPairingDiscovery() {
        link.setPairingWindow(true)
    }

    fun stopPairingDiscovery() {
        link.setPairingWindow(false)
    }

    // Pairing, unpairing and manual connects change which hub the app talks to; they run
    // one at a time so a slow one cannot finish after, and overwrite, a newer one.
    suspend fun pairWithCode(code: String, hub: DiscoveredHub?): LinkPairResult = hubChange {
        val result = link.pairWithCode(code, hub)
        if (result == LinkPairResult.Paired) onPaired()
        result
    }

    suspend fun pairWithLink(raw: String): LinkPairResult = hubChange {
        val result = link.pairWithLink(raw)
        if (result == LinkPairResult.Paired) onPaired()
        result
    }

    suspend fun forgetLink() = hubChange {
        link.forgetLink()
        hubEpoch += 1
        _failure.value = null
        lastLinkRefreshAt = 0L
        if (legacyConfig() != null) {
            if (foreground) restartStream()
            scope.launch { refresh() }
        } else {
            stopStream()
        }
    }

    private suspend fun onPaired() {
        hubEpoch += 1
        // The phone may hold a snapshot from a previous destination. Showing it
        // while the first frame from the newly paired hub is in flight is what
        // makes the home page briefly claim that no device is online (or repeat
        // the previous connection's error). Drop it and wait for one real read.
        clearCachedSnapshot()
        lastLinkRefreshAt = 0L
        refresh()
        if (foreground) restartStream()
    }

    private suspend fun clearCachedSnapshot() {
        mutex.withLock { _snapshot.value = null }
        externalMutex.withLock {
            SnapshotFile.write(appContext, null)
            persistedStamp = null
            publishedStamp = null
        }
        _failure.value = null
        failureCount = 0
        loadedHistoryRevision = null
        inflightHistoryRevision = null
        prefs.edit { it[RemoteKeys.failures] = 0 }
    }

    // ---------------------------------------------------------------- connection

    private fun legacyConfig(): HubConfig? = manual

    private fun currentConfigs(): List<HubConfig> =
        if (link.binding.value != null) link.configs() else listOfNotNull(legacyConfig())

    private fun startStream() {
        synchronized(streamLock) {
            if (streamJob?.isActive == true) return
            val generation = streamGeneration
            val epoch = hubEpoch
            streamJob = scope.launch {
                val backoff = ReconnectBackoff()
                while (isActive && foreground && generation == streamGeneration) {
                    val linked = link.binding.value != null
                    val configs = currentConfigs()
                    if (configs.isEmpty() && !linked) break
                    var success = false
                    var refused = 0
                    if (configs.isEmpty()) {
                        apply(HubOutcome.Failure(HubFailure.Unreachable))
                    }
                    for (config in configs) {
                        if (!isActive || !foreground || generation != streamGeneration) break
                        val events = Channel<HubOutcome>(Channel.UNLIMITED)
                        val applyJob = launch {
                            for (outcome in events) apply(outcome, baseUrl = config.baseUrl, epoch = epoch)
                        }
                        try {
                            client.stream("${config.baseUrl}/api/stats/stream", config.credential) { outcome ->
                                events.trySend(outcome)
                                if (outcome !is HubOutcome.Failure) success = true
                            }
                        } catch (error: CancellationException) {
                            events.close()
                            applyJob.cancel()
                            throw error
                        } catch (_: CredentialRefusedException) {
                            refused += 1
                        } catch (_: IOException) {
                            // The next candidate (or the next loop) opens the stream again.
                        } finally {
                            events.close()
                            applyJob.join()
                        }
                        if (success) break
                    }
                    if (!foreground || generation != streamGeneration || epoch != hubEpoch) break
                    if (!success && configs.isNotEmpty() && refused == configs.size) {
                        apply(HubOutcome.Failure(HubFailure.Insecure), epoch = epoch)
                    }
                    if (success) {
                        backoff.reset()
                        delay(RETRY_AFTER_STREAM_MS)
                    } else {
                        delay(backoff.nextDelayMs())
                    }
                }
            }
        }
    }

    private fun stopStream() {
        synchronized(streamLock) {
            streamGeneration += 1
            client.cancelStream()
            streamJob?.cancel()
            streamJob = null
        }
    }

    private fun restartStream() {
        if (!foreground) return
        stopStream()
        startStream()
    }

    private suspend fun handleNetworkChanged() {
        if (foreground) restartStream()
    }

    private fun noteLinkSuccess(baseUrl: String) {
        if (link.binding.value == null) return
        link.noteSuccess(baseUrl)
        val now = System.currentTimeMillis()
        if (now - lastLinkRefreshAt < LINK_REFRESH_INTERVAL_MS) return
        lastLinkRefreshAt = now
        scope.launch { link.refreshFromHub(baseUrl) }
    }

    private suspend fun apply(
        outcome: HubOutcome,
        forceHistory: Boolean = false,
        baseUrl: String? = null,
        epoch: Int? = null
    ) {
        val snapshot: StatsSnapshot?
        val cancel: Boolean
        mutex.withLock {
            // A result from before a hub switch; checked under the lock the switch's own
            // apply also takes, so it cannot slip in after the new hub's state.
            if (epoch != null && epoch != hubEpoch) return
            val next = reduceSnapshot(_snapshot.value, outcome)
            _snapshot.value = next
            when (outcome) {
                is HubOutcome.Stats -> {
                    _failure.value = null
                    if (failureCount != 0) {
                        failureCount = 0
                        prefs.edit { it[RemoteKeys.failures] = 0 }
                    }
                    snapshot = next
                    cancel = false
                }
                is HubOutcome.Freshness -> {
                    snapshot = next
                    cancel = false
                }
                is HubOutcome.Failure -> {
                    _failure.value = outcome.failure
                    failureCount += 1
                    prefs.edit { it[RemoteKeys.failures] = failureCount }
                    snapshot = null
                    cancel = failureCount >= 2
                }
            }
        }
        if (cancel) {
            externalMutex.withLock {
                if (islandVisible) FocusNotifications.cancel(appContext)
                islandVisible = false
            }
            return
        }
        if (snapshot != null) publishCurrent(force = false)
        if (outcome is HubOutcome.Stats) {
            baseUrl?.let(::noteLinkSuccess)
            refreshHistory(outcome.snapshot.historyRevision, forceHistory, baseUrl)
        }
    }

    private fun refreshHistory(revision: String, force: Boolean, baseUrl: String?) {
        val key = revision.ifEmpty { "" }
        val generation = synchronized(historyLock) {
            if (!force && key.isNotEmpty() && key == loadedHistoryRevision) return
            if (!force && key.isEmpty() && loadedHistoryRevision != null) return
            if (!force && inflightHistoryRevision == key) return
            inflightHistoryRevision = key
            historyJob?.cancel()
            ++historyGeneration
        }
        historyJob = scope.launch {
            val days = loadHistoryDays(baseUrl)
            if (!isActive || generation != historyGeneration) return@launch
            if (days == null) {
                synchronized(historyLock) {
                    if (generation != historyGeneration) return@launch
                    if (inflightHistoryRevision == key) inflightHistoryRevision = null
                    loadedHistoryRevision = key.ifEmpty { "loaded" }
                }
                return@launch
            }
            val published = mutex.withLock {
                if (generation != historyGeneration) return@withLock false
                val current = _snapshot.value ?: return@withLock false
                if (key.isNotEmpty() && current.historyRevision != key) return@withLock false
                _snapshot.value = current.copy(historyDaily = days.overlayLiveToday(current.daily))
                synchronized(historyLock) {
                    if (generation == historyGeneration) {
                        loadedHistoryRevision = key.ifEmpty { "loaded" }
                        inflightHistoryRevision = null
                    }
                }
                true
            }
            if (published) publishCurrent(force = false)
        }
    }

    private fun configFor(baseUrl: String?): HubConfig? {
        val configs = currentConfigs()
        if (baseUrl == null) return configs.firstOrNull()
        return configs.firstOrNull { it.baseUrl == baseUrl } ?: configs.firstOrNull()
    }

    private fun loadHistoryDays(baseUrl: String?): List<DayUsage>? {
        val config = configFor(baseUrl) ?: return null
        val raw = try {
            client.get("${config.baseUrl}/api/history", config.credential)
        } catch (error: CancellationException) {
            throw error
        } catch (_: IOException) {
            return null
        }
        if (raw.status !in 200..299) return null
        return try {
            StatsParser.parseHistoryDays(raw.body)
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun publishCurrent(force: Boolean) {
        externalMutex.withLock {
            val snapshot = _snapshot.value ?: return@withLock
            val stamp = snapshot.surfaceStamp()
            if (stamp != persistedStamp) {
                SnapshotFile.write(appContext, snapshot)
                persistedStamp = stamp
            }
            val widgetsDue = publishedStamp != stamp && (publishedStamp == null || !foreground || force)
            if (widgetsDue) {
                WidgetUpdater.update(appContext)
                publishedStamp = stamp
            }
            val showIsland = _islandEnabled.value && failureCount < 2
            if (showIsland && (!islandVisible || widgetsDue)) {
                FocusNotifications.publish(appContext, snapshot.withLimitLayout(_limitLayout.value))
                islandVisible = true
            } else if (!showIsland && islandVisible) {
                FocusNotifications.cancel(appContext)
                islandVisible = false
            }
        }
    }

    private companion object {
        const val BACKGROUND_DISCOVERY_MS = 4_000L
        const val RETRY_AFTER_STREAM_MS = 1_000L
        const val LINK_REFRESH_INTERVAL_MS = 60_000L
        const val DISPLAY_SETTLE_MS = 500L
    }
}
