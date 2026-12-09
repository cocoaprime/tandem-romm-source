package io.github.zahakj.tandem.ui

import io.github.zahakj.tandem.data.HomeFolder
import io.github.zahakj.tandem.data.IconGridConfig
import io.github.zahakj.tandem.data.IconGridStore
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Exercise the arranged-folder close handler used by HomeFolderPanel, not the plain System popup. */
class SystemFolderReturnTest {
    private lateinit var previous: IconGridConfig
    private var previousOpen: String? = null
    private var previousHome: String? = null

    @Before fun prepare() {
        previous = IconGridStore.config
        previousOpen = IconGrid.openFolder
        previousHome = FocusMemory.get(Route.Home.key)
    }

    @After fun restore() {
        IconGridStore.update { previous }
        IconGrid.openFolder = previousOpen
        previousHome?.let { FocusMemory.remember(Route.Home.key, it) } ?: FocusMemory.forget(Route.Home.key)
    }

    @Test fun arrangedPlatformReturnsFromRemoteTileToItsSystemNotContinue() {
        val folder = HomeFolder("fixture-system", "Fixture platform", system = "gba")
        IconGridStore.update { IconGridConfig(folders = listOf(folder)) }
        IconGrid.openFolder = folder.id
        FocusMemory.remember(Route.Home.key, HomeExtras.RESUME)
        FocusMemory.remember(IconGrid.folderRoute(folder.id), "romm-game:fixture:4:9")
        val tick = Nav.focusTick

        SystemFolders.back()

        assertNull(IconGrid.openFolder)
        assertEquals("s:gba", FocusMemory.get(Route.Home.key))
        assertEquals(tick + 1, Nav.focusTick)
    }

    @Test fun remoteOnlyArrangedPlatformReturnsToItsOwnSystemNotTheFirstTile() {
        val folder = HomeFolder("fixture-remote", "Fixture platform", system = "romm:4")
        IconGridStore.update { IconGridConfig(folders = listOf(folder)) }
        IconGrid.openFolder = folder.id
        FocusMemory.remember(Route.Home.key, "s:first")

        SystemFolders.back()

        assertEquals("s:romm:4", FocusMemory.get(Route.Home.key))
    }

    @Test fun rootCustomFolderRestoresItsFolderTile() {
        val folder = HomeFolder("fixture-custom", "Fixture folder")
        IconGridStore.update { IconGridConfig(folders = listOf(folder)) }
        IconGrid.openFolder = folder.id
        FocusMemory.remember(Route.Home.key, HomeExtras.RESUME)

        SystemFolders.back()

        assertEquals("folder:${folder.id}", FocusMemory.get(Route.Home.key))
    }

    @Test fun nestedFolderBackKeepsTheParentFolderAndItsChildHighlighted() {
        val child = HomeFolder("fixture-child", "Child")
        val parent = HomeFolder("fixture-parent", "Parent", items = listOf("folder:${child.id}"), system = "gba")
        IconGridStore.update { IconGridConfig(folders = listOf(parent, child)) }
        IconGrid.openFolder = child.id
        FocusMemory.remember(Route.Home.key, "s:original")

        var backSounds = 0
        SystemFolders.back { backSounds++ }

        assertEquals(1, backSounds)
        assertEquals(parent.id, IconGrid.openFolder)
        assertEquals("folder:${child.id}", FocusMemory.get(IconGrid.folderRoute(parent.id)))
        assertEquals("s:original", FocusMemory.get(Route.Home.key))
        SystemFolders.back()
        assertNull(IconGrid.openFolder)
        assertEquals("s:gba", FocusMemory.get(Route.Home.key))
    }

    @Test fun closingNothingDoesNotMoveHomeFocus() {
        IconGrid.openFolder = null
        FocusMemory.remember(Route.Home.key, "s:original")
        val tick = Nav.focusTick
        SystemFolders.back()
        assertEquals("s:original", FocusMemory.get(Route.Home.key))
        assertEquals(tick, Nav.focusTick)
    }
}
