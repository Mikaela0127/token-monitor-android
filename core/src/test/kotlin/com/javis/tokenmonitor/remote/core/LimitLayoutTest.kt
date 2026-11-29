package com.javis.tokenmonitor.remote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LimitLayoutTest {
    private fun provider(id: String, used: Double?, account: String = "") = LimitProvider(
        provider = id,
        status = "ok",
        stale = false,
        planLabel = "",
        accountKey = account,
        windows = if (used == null) {
            listOf(LimitWindow(label = "Credits", kind = "credits", remaining = 5.0, metric = "credits"))
        } else {
            listOf(
                LimitWindow(label = "5h", kind = "session", usedPercent = used / 2),
                LimitWindow(label = "Weekly", kind = "weekly", usedPercent = used)
            )
        }
    )

    private val claude = provider("claude", 30.0)
    private val codex = provider("codex", 80.0)
    private val deepseek = provider("deepseek", null)
    private val gemini = provider("gemini", 50.0)
    private val all = listOf(deepseek, claude, codex, gemini)

    private fun ids(list: List<LimitProvider>) = list.map { it.provider }

    @Test
    fun defaultOrderIsLeastRemainingFirstWithUnmeteredLast() {
        assertEquals(listOf("codex", "gemini", "claude", "deepseek"), ids(all.arranged(LimitLayout())))
    }

    @Test
    fun hiddenProvidersAreLeftOutButStillListedForSettings() {
        val layout = LimitLayout().withVisible("codex", false)
        assertEquals(listOf("gemini", "claude", "deepseek"), ids(all.arranged(layout)))
        assertEquals(listOf("codex", "gemini", "claude", "deepseek"), ids(all.inLayoutOrder(layout)))
        assertTrue(layout.isHidden(codex))
        assertFalse(layout.withVisible("codex", true).isHidden(codex))
    }

    @Test
    fun movingPinsACustomOrderAndNewProvidersAppend() {
        val shown = all.inLayoutOrder(LimitLayout())
        val layout = LimitLayout().moved(shown, "claude", -1)
        assertEquals(listOf("codex", "claude", "gemini", "deepseek"), ids(all.arranged(layout)))
        // A provider that appears later goes after the pinned ones.
        val kimi = provider("kimi", 99.0)
        assertEquals(listOf("codex", "claude", "gemini", "deepseek", "kimi"), ids((all + kimi).arranged(layout)))
        assertEquals(ids(all.arranged(LimitLayout())), ids(all.arranged(layout.withDefaultOrder())))
    }

    @Test
    fun movingAtTheEdgeOrAnUnknownKeyChangesNothing() {
        val shown = all.inLayoutOrder(LimitLayout())
        assertEquals(LimitLayout(), LimitLayout().moved(shown, "codex", -1))
        assertEquals(LimitLayout(), LimitLayout().moved(shown, "nope", 1))
    }

    @Test
    fun absentProvidersKeepTheirPlaceInTheStoredOrder() {
        val layout = LimitLayout(order = listOf("gemini", "claude", "codex"))
        val now = listOf(claude, codex)
        val moved = layout.moved(now.inLayoutOrder(layout), "codex", -1)
        assertEquals(listOf("codex", "claude", "gemini"), moved.order)
    }

    @Test
    fun accountsOfOneProviderAreSeparate() {
        val personal = provider("codex", 10.0, "sha256:aa")
        val team = provider("codex", 90.0, "sha256:bb")
        val layout = LimitLayout().withVisible(personal.layoutKey(), false)
        assertEquals(listOf(team), listOf(personal, team).arranged(layout))
        assertEquals("codex|sha256:aa", personal.layoutKey())
    }

    @Test
    fun encodingRoundTrips() {
        val layout = LimitLayout(hidden = setOf("codex|sha256:aa", "claude"), order = listOf("gemini", "claude"))
        val back = LimitLayout.decode(LimitLayout.encodeHidden(layout), LimitLayout.encodeOrder(layout))
        assertEquals(layout, back)
        assertEquals(LimitLayout(), LimitLayout.decode(null, ""))
    }
}
