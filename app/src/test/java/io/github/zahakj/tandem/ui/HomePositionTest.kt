package io.github.zahakj.tandem.ui

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Back from a platform must return to that platform, whichever kind of game was highlighted. */
class HomePositionTest {
    private lateinit var previousRoute: Route
    private var previousHome: String? = null
    private var previousIconFolder: String? = null

    @Before fun prepare() {
        previousRoute = Nav.route
        previousHome = FocusMemory.get(Route.Home.key)
        previousIconFolder = IconGrid.openFolder
        Nav.route = Route.Home
        IconGrid.openFolder = null
        FolderPopup.close()
    }

    @After fun restore() {
        ConsoleWorld.reset()
        FolderPopup.close()
        IconGrid.openFolder = previousIconFolder
        Nav.route = previousRoute
        previousHome?.let { FocusMemory.remember(Route.Home.key, it) } ?: FocusMemory.forget(Route.Home.key)
    }

    @Test fun leavingAConsoleWorldRestoresTheSystemDespiteIncidentalGameFocus() {
        ConsoleWorld.enter("gba")
        ConsoleWorld.leave()
        FocusMemory.focused(Route.Home.key, "c:last-played", true)
        assertNull(ConsoleWorld.system)
        assertEquals("s:gba", FocusMemory.get(Route.Home.key))
        assertEquals("s:gba", FocusMemory.returningTo(Route.Home.key))
    }

    @Test fun returningFromTheWorldsPlainPageDoesNotLeaveAnUnreachableSystemTarget() {
        ConsoleWorld.enter("gba")
        assertTrue(rememberHomeSystemReturn(Route.System("gba"), Route.Home, "console"))
        assertNull(ConsoleWorld.system)
        assertEquals("s:gba", FocusMemory.get(Route.Home.key))
    }

    @Test fun remoteGameReturnsToItsPlatformInsteadOfTheFirstHomeTile() {
        val platform = Route.System("gba")
        FocusMemory.remember(Route.Home.key, "s:first-platform")
        FolderPopup.open(platform)
        FocusMemory.remember(platform.key, "romm-game:synthetic:4:9")
        val tick = Nav.focusTick

        FolderPopup.back()

        assertNull(FolderPopup.route)
        assertEquals("s:gba", FocusMemory.get(Route.Home.key))
        assertEquals(tick + 1, Nav.focusTick)
    }

    @Test fun remoteOnlyPlatformReturnsToItsOwnTileInsteadOfTheLastPlayedGame() {
        val platform = Route.System("romm:4")
        FocusMemory.remember(Route.Home.key, "c:last-played")
        FolderPopup.open(platform)
        FocusMemory.remember(platform.key, "romm-game:synthetic:4:9")

        FolderPopup.back()

        assertEquals("s:romm:4", FocusMemory.get(Route.Home.key))
    }

    @Test fun localGameKeepsTheExistingPlatformReturnBehavior() {
        val platform = Route.System("gba")
        FocusMemory.remember(Route.Home.key, "s:gba")
        FolderPopup.open(platform)
        FocusMemory.remember(platform.key, "fixture-local-game")

        FolderPopup.back()

        assertEquals("s:gba", FocusMemory.get(Route.Home.key))
        assertEquals("fixture-local-game", FocusMemory.get(platform.key))
    }

    @Test fun nestedFolderBackReturnsOneLevelBeforeRestoringTheHomePlatform() {
        val platform = Route.System("gba")
        FocusMemory.remember(Route.Home.key, "s:first-platform")
        FolderPopup.open(platform)
        FolderPopup.open(platform.copy(folder = "Fixture folder"))

        FolderPopup.back()

        assertEquals(platform, FolderPopup.route)
        assertEquals("s:first-platform", FocusMemory.get(Route.Home.key))

        FolderPopup.back()

        assertNull(FolderPopup.route)
        assertEquals("s:gba", FocusMemory.get(Route.Home.key))
    }

    @Test fun closingASystemInsideACustomGridFolderKeepsThatFolderContext() {
        IconGrid.openFolder = "fixture-custom-folder"
        FocusMemory.remember(Route.Home.key, "folder:fixture-custom-folder")
        FolderPopup.open(Route.System("gba"))

        FolderPopup.back()

        assertEquals("folder:fixture-custom-folder", FocusMemory.get(Route.Home.key))
        assertEquals("fixture-custom-folder", IconGrid.openFolder)
    }

    @Test fun closingAPopupOverAnotherPageDoesNotChangeHomeFocus() {
        Nav.route = Route.System("outer")
        FocusMemory.remember(Route.Home.key, "s:outer")
        FolderPopup.open(Route.System("gba"))

        FolderPopup.back()

        assertEquals(Route.System("outer"), Nav.route)
        assertEquals("s:outer", FocusMemory.get(Route.Home.key))
    }

    @Test fun systemPageReturnRestoresThePlatformInEveryHomeLayout() {
        val groupRoutes = listOf(Orbit.ROUTE, SpotlightMode.ROUTE, StageMode.ROUTE)
        val previousGroups = groupRoutes.associateWith(FocusMemory::get)
        try {
            for (layout in listOf("grid", "shelves", "list", "carousel", "console", "orbit", "spotlight", "stage")) {
                FocusMemory.remember(Route.Home.key, "c:last-played")
                assertTrue(rememberHomeSystemReturn(Route.System("gba"), Route.Home, layout))
                val target = LayoutFocus.target(layout, LayoutSpot(system = "gba"))
                assertEquals(layout, target.home, FocusMemory.get(Route.Home.key))
                val groupRoute = when (layout) {
                    "orbit" -> Orbit.ROUTE
                    "spotlight" -> SpotlightMode.ROUTE
                    "stage" -> StageMode.ROUTE
                    else -> null
                }
                groupRoute?.let { assertEquals(layout, "s:gba", FocusMemory.get(it)) }
            }
        } finally {
            previousGroups.forEach { (route, key) -> key?.let { FocusMemory.remember(route, it) } ?: FocusMemory.forget(route) }
        }
    }

    @Test fun nestedSystemAndUnrelatedRouteReturnsKeepTheirOwnFocus() {
        FocusMemory.remember(Route.Home.key, "s:original")
        for ((from, to) in listOf(
            Route.System("gba", "Fixture folder") to Route.System("gba"),
            Route.System("gba", "Fixture folder") to Route.Home,
            Route.Collection("fixture-collection") to Route.Home,
            Route.SettingsPage("fixture-settings") to Route.Settings,
        )) assertFalse(rememberHomeSystemReturn(from, to, "grid"))
        assertEquals("s:original", FocusMemory.get(Route.Home.key))
    }
}
