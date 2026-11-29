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
 * when the finger lifts. Cards use the LazyColumn item key [itemKey].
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
        order = keys
        offset = 0f
        draggingKey = key
    }

    fun drag(dy: Float) {
        val key = draggingKey ?: return
        offset += dy
        val items = listState.layoutInfo.visibleItemsInfo
        val current = items.firstOrNull { it.key == itemKey(key) } ?: return
        val top = current.offset + offset
        val middle = top + current.size / 2f
        val target = items.firstOrNull { info ->
            val other = info.key as? String ?: return@firstOrNull false
            other != current.key && other.startsWith(PREFIX) &&
                middle >= info.offset && middle <= info.offset + info.size
        } ?: return
        val targetKey = (target.key as String).removePrefix(PREFIX)
        val from = order.indexOf(key)
        val to = order.indexOf(targetKey)
        if (from < 0 || to < 0) return
        order = order.toMutableList().apply { add(to, removeAt(from)) }
        // The dragged card's slot moved; shift the offset by as much so it stays under the finger.
        val newSlot = if (to > from) target.offset + target.size - current.size else target.offset
        offset = top - newSlot
    }

    fun end() {
        if (draggingKey == null) return
        val result = order
        draggingKey = null
        offset = 0f
        onCommit(result)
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
                    drag.drag(amount.y)
                },
                onDragEnd = { drag.end() },
                onDragCancel = { drag.end() }
            )
        }
}
