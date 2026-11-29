package com.javis.tokenmonitor.remote.core

/**
 * Which limit providers the phone shows and in what order, like the desktop's
 * "Home limit providers" setting. A provider is identified by [layoutKey], so two
 * accounts of the same provider can be shown, hidden and moved separately.
 *
 * With no custom order, providers are sorted least remaining first (the desktop
 * default). With a custom order, known keys keep that order and providers that
 * appear later are appended in the default order. Hidden keys stay hidden until
 * shown again, even while the hub does not report them.
 */
data class LimitLayout(
    val hidden: Set<String> = emptySet(),
    val order: List<String> = emptyList()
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
        // Keep keys of providers the hub does not report right now, so their place
        // survives a temporary absence.
        val absent = order.filter { it !in keys }
        return copy(order = keys + absent)
    }

    fun withDefaultOrder(): LimitLayout = copy(order = emptyList())

    companion object {
        private const val SEPARATOR = "\n"

        fun decode(hidden: String?, order: String?): LimitLayout = LimitLayout(
            hidden = split(hidden).toSet(),
            order = split(order).distinct()
        )

        fun encodeHidden(layout: LimitLayout): String = layout.hidden.sorted().joinToString(SEPARATOR)

        fun encodeOrder(layout: LimitLayout): String = layout.order.joinToString(SEPARATOR)

        private fun split(raw: String?): List<String> =
            raw.orEmpty().split(SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }
    }
}

/** Stable identity of one provider account; `accountKey` is a hash or empty. */
fun LimitProvider.layoutKey(): String =
    if (accountKey.isBlank()) provider else "$provider|$accountKey"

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

/** The providers to show, in display order. */
fun List<LimitProvider>.arranged(layout: LimitLayout): List<LimitProvider> =
    inLayoutOrder(layout).filterNot(layout::isHidden)

/** The snapshot as the user chose to see it; other fields are unchanged. */
fun StatsSnapshot.withLimitLayout(layout: LimitLayout): StatsSnapshot =
    copy(providers = providers.arranged(layout))
