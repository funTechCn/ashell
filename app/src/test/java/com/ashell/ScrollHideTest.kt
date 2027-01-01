package com.ashell

import com.ashell.ui.ScrollHideTracker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollHideTest {
    @Test
    fun hidesOnScrollDownAndShowsAgainWhenScrollingUpOrAtTop() {
        val tracker = ScrollHideTracker(threshold = 16)
        assertTrue(tracker.visible)
        assertFalse(tracker.onScroll(1, 0))
        assertFalse(tracker.onScroll(2, 100))
        assertFalse(tracker.visible)
        assertTrue(tracker.onScroll(1, 50))
        assertTrue(tracker.visible)
        assertFalse(tracker.onScroll(3, 0))
        assertTrue(tracker.onScroll(0, 0))
    }

    @Test
    fun ignoresSmallJitter() {
        val tracker = ScrollHideTracker(threshold = 16)
        assertTrue(tracker.onScroll(0, 10))
        assertTrue(tracker.visible)
        assertTrue(tracker.onScroll(0, 20))
        assertTrue(tracker.visible)
    }
}
