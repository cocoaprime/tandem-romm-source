package io.github.zahakj.tandem.ui

/** Restore the platform being left, independently of a local/remote game selection or stale Home target. */
internal fun rememberHomeSystemReturn(from: Route?, to: Route, layout: String): Boolean {
    if (to != Route.Home || from !is Route.System || from.folder != null) return false
    if (layout == "console") ConsoleWorld.reset()
    val target = LayoutFocus.target(layout, LayoutSpot(system = from.platformId))
    target.home?.let { FocusMemory.restore(Route.Home.key, it) }
    // These Home layouts focus a stage; the platform is remembered separately from that stage's focus key.
    // Retain each stage's remembered game/cover while returning to the correct platform group.
    target.group?.let { group ->
        val route = when (layout) {
            "orbit" -> Orbit.ROUTE
            "spotlight" -> SpotlightMode.ROUTE
            "stage" -> StageMode.ROUTE
            else -> null
        }
        route?.let { FocusMemory.remember(it, group) }
    }
    return true
}
