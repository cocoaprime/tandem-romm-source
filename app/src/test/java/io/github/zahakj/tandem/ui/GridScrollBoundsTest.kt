package io.github.zahakj.tandem.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class GridScrollBoundsTest {
    private fun distance(
        requested: Float, firstIndex: Int = 6, firstTop: Int = -20,
        lastIndex: Int = 29, lastBottom: Int = 380, total: Int = 30,
    ) = gridFocusScrollDistance(requested, firstIndex, firstTop, lastIndex, lastBottom,
        totalItems = total, viewportEnd = 400, afterPadding = 40)

    @Test fun bottomPaddingNeverRequestsMoreThanTheGridCanScroll() {
        assertEquals(20f, distance(70f), 0.001f)
        assertEquals(10f, distance(10f), 0.001f)
    }

    @Test fun heldDownSettlesAtTheEndAndUpCanImmediatelyMoveAgain() {
        var bottom = 380
        repeat(100) {
            val delta = distance(70f, lastBottom = bottom)
            bottom -= delta.toInt()
        }
        assertEquals(360, bottom)
        assertEquals(0f, distance(70f, lastBottom = bottom), 0.001f)
        assertEquals(-70f, distance(-70f, lastBottom = bottom), 0.001f)
    }

    @Test fun heldUpSettlesAtTheStartAndDownCanImmediatelyMoveAgain() {
        var top = -20
        repeat(100) {
            val delta = distance(-70f, firstIndex = 0, firstTop = top, lastIndex = 11)
            top -= delta.toInt()
        }
        assertEquals(0, top)
        assertEquals(0f, distance(-70f, firstIndex = 0, firstTop = top, lastIndex = 11), 0.001f)
        assertEquals(70f, distance(70f, firstIndex = 0, firstTop = top, lastIndex = 11), 0.001f)
    }

    @Test fun aShortGridDoesNotScrollInEitherDirection() {
        assertEquals(0f, distance(-70f, firstIndex = 0, firstTop = 16, lastBottom = 200), 0.001f)
        assertEquals(0f, distance(70f, firstIndex = 0, firstTop = 16, lastBottom = 200), 0.001f)
    }

    @Test fun middleRowsKeepTheirNormalFocusPadding() {
        assertEquals(70f, distance(70f, lastIndex = 17), 0.001f)
        assertEquals(-70f, distance(-70f, lastIndex = 17), 0.001f)
    }

    @Test fun aPartiallyFilledLastRowStillUsesTheRealContentEnd() {
        assertEquals(20f, distance(70f, lastIndex = 28, total = 29), 0.001f)
        assertEquals(20f, distance(70f, lastIndex = 30, total = 31), 0.001f)
    }

    @Test fun appendingARommPageReleasesTheOldEndLimit() {
        assertEquals(0f, distance(70f, lastBottom = 360), 0.001f)
        assertEquals(70f, distance(70f, lastBottom = 360, total = 60), 0.001f)
    }
}
