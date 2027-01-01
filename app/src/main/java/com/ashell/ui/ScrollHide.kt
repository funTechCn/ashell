package com.ashell.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow

/**
 * Pure state machine behind the shared "hide the top area while scrolling down, reveal it
 * when scrolling up or back at the top" behaviour used by every list screen.
 */
class ScrollHideTracker(private val threshold: Int = 16) {
    var visible: Boolean = true
        private set
    private var lastIndex = 0
    private var lastOffset = 0

    fun onScroll(index: Int, offset: Int): Boolean {
        val atTop = index == 0 && offset < threshold
        val movedDown = index > lastIndex || (index == lastIndex && offset > lastOffset + threshold)
        val movedUp = index < lastIndex || (index == lastIndex && offset < lastOffset - threshold)
        visible = when {
            atTop -> true
            movedDown -> false
            movedUp -> true
            else -> visible
        }
        lastIndex = index
        lastOffset = offset
        return visible
    }
}

@Composable
fun rememberTopVisible(listState: LazyListState, threshold: Int = 16): Boolean {
    val tracker = remember(threshold) { ScrollHideTracker(threshold) }
    var visible by remember(tracker) { mutableStateOf(true) }
    LaunchedEffect(listState, tracker) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) -> visible = tracker.onScroll(index, offset) }
    }
    return visible
}
