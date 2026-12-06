package io.github.zahakj.tandem.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RommDetailsFocusTest {
    private val local = "game:local"
    private val remote = "romm:remote"
    private val more = "romm-more:test-system"
    private val items = listOf(local, remote, more)

    @Test fun closingDetailsHandsFocusBackToTheSelectedRemoteGame() {
        val route = "test:romm-details:local"
        FocusMemory.remember(route, local)
        assertEquals(local, FocusMemory.resolve(route, items))
        // Navigation changes the remembered item without recomputing the composed target.
        FocusMemory.remember(route, remote)
        val tick = Nav.focusTick

        RommDetails.close()

        assertEquals("Closing must invalidate the old composed focus target", tick + 1, Nav.focusTick)
        assertEquals(remote, FocusMemory.get(route))
        assertEquals(remote, FocusMemory.resolve(route, items))
    }

    @Test fun closingDetailsDoesNotReturnToTheLastPageAction() {
        val route = "test:romm-details:more"
        FocusMemory.remember(route, more)
        assertEquals(more, FocusMemory.resolve(route, items))
        FocusMemory.remember(route, remote)
        val tick = Nav.focusTick

        RommDetails.close()

        assertEquals(tick + 1, Nav.focusTick)
        assertEquals(remote, FocusMemory.resolve(route, items))
    }

    @Test fun aRemoteGameRemovedWhileDetailsAreOpenUsesTheSurvivingNeighbour() {
        val route = "test:romm-details:removed"
        FocusMemory.remember(route, remote)
        FocusMemory.resolve(route, items)

        RommDetails.close()

        assertEquals(more, FocusMemory.resolve(route, listOf(local, more)))
    }
}
