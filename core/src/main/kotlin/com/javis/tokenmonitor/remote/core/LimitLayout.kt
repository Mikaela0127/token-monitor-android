package com.javis.tokenmonitor.remote.core

/**
 * What the Home page shows of each limit provider, like the desktop's "Home limit
 * providers" and "Visible usage items". A provider is identified by [layoutKey], so
 * two accounts of the same provider are set separately. The Limits page always lists
 * every provider and window, in the same order.
 *
 * - Order: with no custom order, providers are sorted least remaining first (the
 *   desktop default). With a custom order, known keys keep that order and providers
 *   that appear later are appended in the default order.
 * - [hidden]: provider keys left off Home. They stay hidden until shown again, even
 *   while the hub does not report them.
 * - Windows: by default a Home card shows the provider's 5-hour (`session`) and
 *   `weekly` windows, or every window when it has neither. [windowsShown] and
 *   [windowsHidden] hold the user's exceptions, keyed by [windowKey].
 */
data class LimitLayout(
    val hidden: Set<String> = emptySet(),
    val order: List<String> = emptyList(),
    val windowsShown: Set<String> = emptySet(),
    val windowsHidden: Set<String> = emptySet()
) {
    val customOrder: Boolean get() = order.isNotEmpty()

    fun isHidden(provider: LimitProvider): Boolean = provider.layoutKey() in hidden

    fun withVisible(key: String, visible: Boolean): LimitLayout =
        copy(hidden = if (visible) hidden - key else hidden + key)

    /** Moves [key] one place up (negative [delta]) or down within [current], and pins the result. */
    fun moved(current: List<LimitProvider>, key: String, delta: Int): LimitLayout {
        val keys = current.map { it.layoutKey() }.toMutableList()
        val from = keys.indexOf(key)
        if (from < 0) return this
        val to = (from + delta).coerceIn(0, keys.lastIndex)
        if (to == from) return this
        keys.add(to, keys.removeAt(from))
        return pinned(keys)
    }

    fun withDefaultOrder(): LimitLayout = copy(order = emptyList())

    /**
     * Applies a drag on Home: [reordered] is the new order of the Home cards' keys. They
     * fill the places those keys hold in [current] (every provider, in display order),
     * so providers that are not on Home keep their places.
     */
    fun reordered(current: List<LimitProvider>, reordered: List<String>): LimitLayout {
        val keys = current.map { it.layoutKey() }
        val moving = reordered.toSet()
        if (moving.size != reordered.size || !keys.containsAll(moving)) return this
        val queue = ArrayDeque(reordered)
        val result = keys.map { key -> if (key in moving) queue.removeFirst() else key }
        if (result == keys) return this
        return pinned(result)
    }

    /**
     * Stores [display] (the providers reported now, in their new order) as the custom
     * order. Keys of providers the hub does not report right now keep their slots in the
     * stored order, so a temporary absence does not demote them.
     */
    private fun pinned(display: List<String>): LimitLayout {
        val present = display.toSet()
        val base = order + display.filter { it !in order }
        val queue = ArrayDeque(display)
        return copy(order = base.map { key -> if (key in present) queue.removeFirst() else key })
    }

    /** The windows a Home card shows for [provider], in the hub's order. */
    fun homeWindows(provider: LimitProvider): List<LimitWindow> {
        val defaults = defaultHomeWindows(provider)
        return provider.windows.filter { window ->
            val key = windowKey(provider, window)
            when {
                key in windowsHidden -> false
                key in windowsShown -> true
                else -> window in defaults
            }
        }
    }

    fun withWindow(provider: LimitProvider, window: LimitWindow, visible: Boolean): LimitLayout {
        val key = windowKey(provider, window)
        // Store only exceptions to the default, so a default that changes later still applies.
        val byDefault = window in defaultHomeWindows(provider)
        return copy(
            windowsShown = if (visible && !byDefault) windowsShown + key else windowsShown - key,
            windowsHidden = if (!visible && byDefault) windowsHidden + key else windowsHidden - key
        )
    }

    companion object {
        private const val SEPARATOR = "\n"
        private val HOME_KINDS = setOf("session", "weekly")

        fun decode(
            hidden: String?,
            order: String?,
            windowsShown: String? = null,
            windowsHidden: String? = null
        ): LimitLayout = LimitLayout(
            hidden = split(hidden).toSet(),
            order = split(order).distinct(),
            windowsShown = split(windowsShown).toSet(),
            windowsHidden = split(windowsHidden).toSet()
        )

        fun encodeHidden(layout: LimitLayout): String = layout.hidden.sorted().joinToString(SEPARATOR)

        fun encodeOrder(layout: LimitLayout): String = layout.order.joinToString(SEPARATOR)

        fun encodeWindowsShown(layout: LimitLayout): String = layout.windowsShown.sorted().joinToString(SEPARATOR)

        fun encodeWindowsHidden(layout: LimitLayout): String = layout.windowsHidden.sorted().joinToString(SEPARATOR)

        /** Identity of one window of one provider account; the label separates same-kind windows. */
        fun windowKey(provider: LimitProvider, window: LimitWindow): String =
            "${provider.layoutKey()}\t${clean(window.kind)}\t${clean(window.label)}"

        /** Hub text must not contain the separators used when the keys are stored. */
        internal fun clean(text: String): String = text.replace('\n', ' ').replace('\t', ' ')

        private fun defaultHomeWindows(provider: LimitProvider): List<LimitWindow> {
            val preferred = provider.windows.filter { it.kind in HOME_KINDS }
            return preferred.ifEmpty { provider.windows }
        }

        private fun split(raw: String?): List<String> =
            raw.orEmpty().split(SEPARATOR).filter { it.isNotBlank() }
    }
}

/** Stable identity of one provider account; `accountKey` is a hash or empty. */
fun LimitProvider.layoutKey(): String = LimitLayout.clean(
    if (accountKey.isBlank()) provider else "$provider|$accountKey"
)

/** Highest used share among the provider's metered windows, or null when it has none. */
internal fun LimitProvider.peakUsedPercent(): Double? = windows
    .mapNotNull { window -> window.usedPercent?.takeIf { window.showMeter && it.isFinite() && it >= 0 } }
    .maxOrNull()

/** Every provider, hidden ones included, in display order (for the settings list). */
fun List<LimitProvider>.inLayoutOrder(layout: LimitLayout): List<LimitProvider> {
    // Least remaining first; providers without a meter keep the hub's order at the end.
    val byDefault = withIndex().sortedWith(
        compareBy<IndexedValue<LimitProvider>> { it.value.peakUsedPercent() == null }
            .thenByDescending { it.value.peakUsedPercent() ?: 0.0 }
            .thenBy { it.index }
    ).map { it.value }
    if (!layout.customOrder) return byDefault
    val rank = layout.order.withIndex().associate { it.value to it.index }
    val pinned = byDefault.filter { it.layoutKey() in rank }.sortedBy { rank.getValue(it.layoutKey()) }
    val fresh = byDefault.filter { it.layoutKey() !in rank }
    return pinned + fresh
}

/** The providers shown on Home, in display order. */
fun List<LimitProvider>.arranged(layout: LimitLayout): List<LimitProvider> =
    inLayoutOrder(layout).filterNot(layout::isHidden)

/** The snapshot as Home shows it: Home providers with their chosen windows only. */
fun StatsSnapshot.withLimitLayout(layout: LimitLayout): StatsSnapshot =
    copy(providers = providers.arranged(layout).map { it.copy(windows = layout.homeWindows(it)) })
