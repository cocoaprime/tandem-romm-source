package io.github.zahakj.tandem.ui

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import org.junit.Assert.assertEquals
import org.junit.Test

class ToastsTest {
    @Test fun repeatingIdenticalTextInvalidatesTheDismissalEffectKey() {
        val observer = SnapshotStateObserver { it() }
        try {
            val text = "Enter an explicit http:// RoMM server URL first, then allow HTTP"
            Toasts.show(text)
            Snapshot.sendApplyNotifications()
            observer.start()
            var invalidations = 0
            // ToastHost observes this ID as its LaunchedEffect key, separately on each display.
            observer.observeReads(Any(), { invalidations++ }) { Toasts.id }
            observer.observeReads(Any(), { invalidations++ }) { Toasts.id }
            Toasts.show(text)
            Snapshot.sendApplyNotifications()
            assertEquals(2, invalidations)
            assertEquals(Toasts.DEFAULT_MS, Toasts.shownMs)
        } finally {
            observer.stop()
            observer.clear()
            Toasts.message = null
        }
    }
}
