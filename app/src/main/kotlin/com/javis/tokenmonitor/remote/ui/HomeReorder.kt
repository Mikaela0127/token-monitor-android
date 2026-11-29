package com.javis.tokenmonitor.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * Long-press-and-drag reordering of the Home limit cards inside the page's LazyColumn.
 * While a drag runs, [order] is the local card order; the new order is committed once,
 * when the finger lifts (a cancelled gesture discards it). Cards use the LazyColumn
 * item key [itemKey].
 */
@Stable
internal class HomeCardDrag(
    private val listState: LazyListState,
    private val onCommit: (List<String>) -> Unit
) {
    var draggingKey by mutableStateOf<String?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    private var order by mutableStateOf<List<String>>(emptyList())

    /** The card order to draw: the drag's local order while dragging, otherwise [keys]. */
    fun displayed(keys: List<String>): List<String> {
        if (draggingKey == null) return keys
        // Cards can come or go while dragging (a live update); keep the dragged order for
        // the ones still present and put new ones at the end.
        return order.filter { it in keys } + keys.filter { it !in order }
    }

    fun start(key: String, keys: List<String>) {
        // A second finger long-pressing another card must not take over the running drag.
        if (draggingKey != null) return
        order = keys
        offset = 0f
        draggingKey = key
    }

    fun drag(key: String, dy: Float) {
        if (draggingKey != key) return
        offset += dy
        val items = listState.layoutInfo.visibleItemsInfo
        val cards = items.filter { (it.key as? String)?.startsWith(PREFIX) == true }
        // Swapping changes [order] at once but the layout only on the next frame. Until the
        // laid-out cards match [order], positions are stale, so only move the card.
        val laidOut = cards.map { (it.key as String).removePrefix(PREFIX) }
        // Compare only the cards both lists know, so a card added or removed by a live
        // update does not block swapping for the rest of the drag.
        if (laidOut.filter { it in order } != order.filter { it in laidOut }) return
        val position = laidOut.indexOf(key)
        if (position < 0) return
        val current = cards[position]
        val top = current.offset + offset
        val middle = top + current.size / 2f
        // Swap only with the laid-out neighbour in the direction of travel, once the dragged
        // card's middle passes that card's middle. Comparing middles (not "inside its
        // bounds") keeps a short card dragged over a tall one from swapping back and forth.
        val target = when {
            dy > 0 -> cards.getOrNull(position + 1)?.takeIf { middle > it.offset + it.size / 2f }
            dy < 0 -> cards.getOrNull(position - 1)?.takeIf { middle < it.offset + it.size / 2f }
            else -> null
        } ?: return
        val from = order.indexOf(key)
        val to = order.indexOf((target.key as String).removePrefix(PREFIX))
        if (from < 0 || to < 0) return
        // LazyColumn keeps the first visible item's key in place; if that item moves, the
        // list would scroll with it. Pin the current scroll position instead.
        if (current.index == listState.firstVisibleItemIndex || target.index == listState.firstVisibleItemIndex) {
            listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        }
        order = order.toMutableList().apply { add(to, removeAt(from)) }
        // The dragged card's slot moved; shift the offset by as much so it stays under the finger.
        val newSlot = if (to > from) target.offset + target.size - current.size else target.offset
        offset = top - newSlot
    }

    /** The finger lifted: commit the order of the cards that still exist ([keys]). */
    fun end(key: String, keys: List<String>) {
        if (draggingKey != key) return
        val result = displayed(keys)
        reset()
        onCommit(result)
    }

    /** The gesture was interrupted (system gesture, card removed): drop the drag. */
    fun cancel(key: String) {
        if (draggingKey == key) reset()
    }

    private fun reset() {
        draggingKey = null
        offset = 0f
    }

    companion object {
        private const val PREFIX = "home:"
        fun itemKey(key: String): String = PREFIX + key
    }
}

@Composable
internal fun rememberHomeCardDrag(listState: LazyListState, onCommit: (List<String>) -> Unit): HomeCardDrag {
    val commit by rememberUpdatedState(onCommit)
    return remember(listState) { HomeCardDrag(listState) { commit(it) } }
}

/** Long-press a card to lift it, then drag it up or down. */
@Composable
internal fun Modifier.homeCardDrag(drag: HomeCardDrag, key: String, keys: List<String>): Modifier {
    val haptic = LocalHapticFeedback.current
    val currentKeys by rememberUpdatedState(keys)
    val lifted = drag.draggingKey == key
    val surface = MaterialTheme.colorScheme.surface
    return this
        .then(
            if (lifted) {
                Modifier
                    .zIndex(1f)
                    .graphicsLayer {
                        translationY = drag.offset
                        scaleX = 1.02f
                        scaleY = 1.02f
                    }
                    // Cards are translucent; back the lifted one so the card below does not show through.
                    .background(surface, RoundedCornerShape(28.dp))
            } else {
                Modifier
            }
        )
        .pointerInput(key) {
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    drag.start(key, currentKeys)
                },
                onDrag = { change, amount ->
                    change.consume()
                    drag.drag(key, amount.y)
                },
                onDragEnd = { drag.end(key, currentKeys) },
                onDragCancel = { drag.cancel(key) }
            )
        }
}
