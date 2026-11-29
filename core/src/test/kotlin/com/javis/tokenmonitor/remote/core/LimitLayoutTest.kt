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
        assertEquals(listOf("gemini", "codex", "claude"), moved.order)
        // The same holds for a drag on Home.
        assertEquals(listOf("gemini", "codex", "claude"), layout.reordered(now.inLayoutOrder(layout), listOf("codex", "claude")).order)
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

    private val antigravity = LimitProvider(
        provider = "antigravity", status = "ok", stale = false, planLabel = "Pro", accountKey = "sha256:cc",
        windows = listOf(
            LimitWindow(label = "Gemini 5-hour", kind = "session", usedPercent = 10.0),
            LimitWindow(label = "Gemini weekly", kind = "weekly", usedPercent = 20.0),
            LimitWindow(label = "Claude/GPT 5-hour", kind = "session", usedPercent = 30.0),
            LimitWindow(label = "Claude/GPT weekly", kind = "weekly", usedPercent = 40.0),
            LimitWindow(label = "Daily", kind = "daily", usedPercent = 5.0)
        )
    )
    private val monthlyOnly = LimitProvider(
        provider = "codex", status = "ok", stale = false, planLabel = "", accountKey = "",
        windows = listOf(LimitWindow(label = "Monthly", kind = "billing", usedPercent = 12.0))
    )

    private fun labels(windows: List<LimitWindow>) = windows.map { it.label }

    @Test
    fun homeShowsSessionAndWeeklyByDefaultOrEverythingWithoutThem() {
        assertEquals(
            listOf("Gemini 5-hour", "Gemini weekly", "Claude/GPT 5-hour", "Claude/GPT weekly"),
            labels(LimitLayout().homeWindows(antigravity))
        )
        assertEquals(listOf("Monthly"), labels(LimitLayout().homeWindows(monthlyOnly)))
    }

    @Test
    fun windowChoicesAreStoredAsExceptionsAndKeepHubOrder() {
        val gemini5h = antigravity.windows[0]
        val daily = antigravity.windows[4]
        val layout = LimitLayout()
            .withWindow(antigravity, gemini5h, false)
            .withWindow(antigravity, daily, true)
        assertEquals(
            listOf("Gemini weekly", "Claude/GPT 5-hour", "Claude/GPT weekly", "Daily"),
            labels(layout.homeWindows(antigravity))
        )
        assertEquals(1, layout.windowsHidden.size)
        assertEquals(1, layout.windowsShown.size)
        // Going back to the default removes the exception instead of storing it.
        val back = layout.withWindow(antigravity, gemini5h, true).withWindow(antigravity, daily, false)
        assertEquals(LimitLayout(), back)
    }

    @Test
    fun windowChoicesRoundTripThroughEncoding() {
        val layout = LimitLayout().withWindow(antigravity, antigravity.windows[0], false)
            .withWindow(antigravity, antigravity.windows[4], true)
        val back = LimitLayout.decode(
            LimitLayout.encodeHidden(layout),
            LimitLayout.encodeOrder(layout),
            LimitLayout.encodeWindowsShown(layout),
            LimitLayout.encodeWindowsHidden(layout)
        )
        assertEquals(layout, back)
        assertEquals(labels(layout.homeWindows(antigravity)), labels(back.homeWindows(antigravity)))
    }

    @Test
    fun draggingHomeCardsKeepsOtherProvidersInPlace() {
        // Display order: codex, gemini, claude, deepseek; gemini is not on Home.
        val layout = LimitLayout().withVisible("gemini", false)
        val shown = all.inLayoutOrder(layout)
        val dragged = layout.reordered(shown, listOf("claude", "codex", "deepseek"))
        assertEquals(listOf("claude", "gemini", "codex", "deepseek"), ids(all.inLayoutOrder(dragged)))
        assertEquals(listOf("claude", "codex", "deepseek"), ids(all.arranged(dragged)))
        // No change, or keys that are not all present, leave the layout alone.
        assertEquals(layout, layout.reordered(shown, listOf("codex", "claude", "deepseek")))
        assertEquals(layout, layout.reordered(shown, listOf("claude", "nope")))
    }

    @Test
    fun separatorsInHubTextDoNotBreakStoredKeys() {
        val odd = LimitProvider(
            provider = "x", status = "ok", stale = false, planLabel = "", accountKey = "a\nb",
            windows = listOf(LimitWindow(label = "five\nhour", kind = "daily", usedPercent = 1.0))
        )
        val layout = LimitLayout().withWindow(odd, odd.windows[0], false)
        val back = LimitLayout.decode(null, null, LimitLayout.encodeWindowsShown(layout), LimitLayout.encodeWindowsHidden(layout))
        assertEquals(layout, back)
        assertEquals(emptyList<LimitWindow>(), back.homeWindows(odd))
    }

    @Test
    fun homeSnapshotKeepsOnlyChosenWindows() {
        val layout = LimitLayout().withWindow(antigravity, antigravity.windows[0], false)
        val snapshot = StatsSnapshot(providers = listOf(antigravity, monthlyOnly)).withLimitLayout(layout.withVisible("codex", false))
        assertEquals(listOf("antigravity"), snapshot.providers.map { it.provider })
        assertEquals(listOf("Gemini weekly", "Claude/GPT 5-hour", "Claude/GPT weekly"), snapshot.providers[0].windows.map { it.label })
    }
}
