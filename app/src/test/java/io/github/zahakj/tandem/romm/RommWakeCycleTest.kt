package io.github.zahakj.tandem.romm

import org.junit.Assert.assertEquals
import org.junit.Test

class RommWakeCycleTest {
    @Test fun launchAndRepeatedAwakeNotificationsDoNotRefresh() {
        val cycle = RommWakeCycle(true, true)
        repeat(5) { assertEquals(0, cycle.update(true, true)) }
    }

    @Test fun screenOnThenUnlockAndDisplayNotificationsRefreshOnlyOnce() {
        val cycle = RommWakeCycle(true, true)
        assertEquals(0, cycle.update(false, false))
        assertEquals(0, cycle.update(true, false))
        assertEquals(1, cycle.update(true, true))
        repeat(5) { assertEquals(1, cycle.update(true, true)) }
    }

    @Test fun displayCanWakeBeforePowerBecomesInteractive() {
        val cycle = RommWakeCycle(true, true)
        cycle.update(false, false)
        assertEquals(0, cycle.update(false, true))
        assertEquals(1, cycle.update(true, true))
    }

    @Test fun primaryDisplayCloseAndOpenRefreshesWhileDeviceStaysInteractive() {
        val cycle = RommWakeCycle(true, true)
        assertEquals(0, cycle.update(true, false))
        assertEquals(1, cycle.update(true, true))
    }

    @Test fun deviceSleepRefreshesEvenIfDisplayStateIsUnavailable() {
        val cycle = RommWakeCycle(true, true)
        assertEquals(0, cycle.update(false, true))
        assertEquals(1, cycle.update(true, true))
    }

    @Test fun eachSeparateSleepCycleRefreshesOnce() {
        val cycle = RommWakeCycle(true, true)
        repeat(3) { index ->
            assertEquals(index, cycle.update(false, false))
            assertEquals(index, cycle.update(false, false))
            assertEquals(index + 1, cycle.update(true, true))
        }
    }

    @Test fun processStartedAsleepRecognizesFirstWake() {
        val cycle = RommWakeCycle(false, false)
        assertEquals(0, cycle.update(false, false))
        assertEquals(1, cycle.update(true, true))
    }
}
