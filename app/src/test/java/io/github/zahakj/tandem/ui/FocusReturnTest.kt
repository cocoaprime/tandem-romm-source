package io.github.zahakj.tandem.ui

import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class FocusReturnTest {
    private val route = "fixture-focus-return"

    @After fun clear() {
        FocusMemory.hold(route, "s:platform", false)
        FocusMemory.hold(route, "resume", false)
        FocusMemory.forget(route)
    }

    @Test fun incidentalFocusCannotReplacePendingPlatform() {
        FocusMemory.restore(route, "s:platform")
        FocusMemory.focused(route, "resume", true)
        assertEquals("s:platform", FocusMemory.get(route))
        assertEquals("s:platform", FocusMemory.returningTo(route))
        assertFalse(FocusMemory.movedOn(route, "s:platform"))
    }

    @Test fun SuccessfulHandoffAllowsNormalNavigationAgain() {
        FocusMemory.restore(route, "s:platform")
        FocusMemory.focused(route, "s:platform", true)
        assertNull(FocusMemory.returningTo(route))
        FocusMemory.focused(route, "resume", true)
        assertEquals("resume", FocusMemory.get(route))
        assertTrue(FocusMemory.movedOn(route, "s:platform"))
    }

    @Test fun missingDestinationFallsBackWithoutHoldingFocus() {
        FocusMemory.resolve(route, listOf("s:platform", "s:next"))
        FocusMemory.restore(route, "s:platform")
        assertEquals("s:next", FocusMemory.resolve(route, listOf("s:next")))
        assertNull(FocusMemory.returningTo(route))
    }

    @Test fun emptyLoadingListDoesNotDiscardDestination() {
        FocusMemory.restore(route, "s:platform")
        assertNull(FocusMemory.resolve(route, emptyList()))
        assertEquals("s:platform", FocusMemory.returningTo(route))
        assertEquals("s:platform", FocusMemory.resolve(route, listOf("resume", "s:platform")))
    }

    @Test fun explicitNavigationSupersedesPendingReturn() {
        FocusMemory.restore(route, "s:platform")
        FocusMemory.remember(route, "s:other")
        assertNull(FocusMemory.returningTo(route))
        assertEquals("s:other", FocusMemory.get(route))
    }

    @Test fun forgettingScreenCancelsReturn() {
        FocusMemory.restore(route, "s:platform")
        FocusMemory.forget(route)
        assertNull(FocusMemory.returningTo(route))
        assertNull(FocusMemory.get(route))
    }
}
