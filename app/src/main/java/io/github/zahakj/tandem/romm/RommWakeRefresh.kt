package io.github.zahakj.tandem.romm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/** Process-wide observation, shared by both screens. No networking is performed by this observer. */
internal object RommWakeRefresh {
    var generation by mutableIntStateOf(0)
        private set
    private var started = false

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        val power = app.getSystemService(PowerManager::class.java)
        val displays = app.getSystemService(DisplayManager::class.java)
        // Android's primary display, independent of which display currently hosts Tandem's library.
        fun displayAwake(): Boolean = when (displays.getDisplay(Display.DEFAULT_DISPLAY)?.state) {
            Display.STATE_OFF, Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND -> false
            else -> true // Missing/unknown state must not invent a sleep cycle.
        }
        val cycle = RommWakeCycle(power.isInteractive, displayAwake())
        fun update(interactive: Boolean = power.isInteractive) {
            generation = cycle.update(interactive, displayAwake())
        }
        displays.registerDisplayListener(object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY) update()
            }
        }, Handler(Looper.getMainLooper()))
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> update(interactive = false)
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> update()
                }
            }
        }, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        })
    }
}
