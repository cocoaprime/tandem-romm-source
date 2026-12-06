package io.github.zahakj.tandem.romm

/** One catalogue invalidation per sleep/wake cycle, even if Android reports wake more than once. */
internal class RommWakeCycle(interactive: Boolean, displayAwake: Boolean) {
    private var awake = interactive && displayAwake
    var generation: Int = 0
        private set

    fun update(interactive: Boolean, displayAwake: Boolean): Int {
        val next = interactive && displayAwake
        if (!awake && next) generation++
        awake = next
        return generation
    }
}
