package io.github.zahakj.tandem.ui

import android.view.KeyEvent
import androidx.compose.runtime.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zahakj.tandem.*
import io.github.zahakj.tandem.data.*
import io.github.zahakj.tandem.romm.*
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** The real icon Home/catalogue/folder UI. Fixtures stay in memory; no server, vault or ROM is opened. */
class HomeGridReturnTest {
    @get:Rule val compose = createComposeRule()
    private val undo = mutableListOf<() -> Unit>()
    private val platform = Platform("fixture", "Fixture platform", "FX", emptyList(), setOf("bin"), emptySet(), emptyList(), emptyList())
    private val local = Game(platform, File("/synthetic/local.bin"), "Fixture local game", null)
    private val remote = RommGameInfo(9, 4, "remote.bin", 1, "Fixture remote game")
    private val serverKey = "a".repeat(64)
    private val remotePlatform = RommPlatformInfo(4, platform.title, slug = platform.id, fsSlug = platform.id, romCount = 1)

    /** Restore delegated state without loading or saving the emulator's existing preferences. */
    @Suppress("UNCHECKED_CAST")
    private fun state(owner: Any, name: String, value: Any?) {
        val field = owner.javaClass.getDeclaredField(name + "\$delegate").apply { isAccessible = true }
        val state = field.get(owner) as MutableState<Any?>
        val old = state.value
        undo += { state.value = old }
        state.value = value
    }

    @After fun restore() {
        compose.runOnIdle {
            IconGrid.openFolder = null
            RommDetails.close()
            undo.asReversed().forEach { it() }
            FocusMemory.forget(Route.Home.key)
        }
    }

    @Test fun localGameBack() = checkReturn(remote = false, details = false)
    @Test fun remoteGameBack() = checkReturn(remote = true, details = false)
    @Test fun remoteDetailsThenBack() = checkReturn(remote = true, details = true)
    @Test fun remoteGameBackAfterScrollingHome() = checkReturn(remote = true, details = false, far = true)
    @Test fun localGameBackAfterScrollingHome() = checkReturn(remote = false, details = false, far = true)

    private fun checkReturn(remote: Boolean, details: Boolean, far: Boolean = false) {
        val library = PlatformLibrary(platform, listOf(local), ArtIndex(emptyList(), roots = emptyList()))
        val libraries = (if (far) (1..24).map { i ->
            val p = platform.copy(id = "before-$i", title = "Platform $i")
            PlatformLibrary(p, listOf(local.copy(platform = p)), ArtIndex(emptyList(), roots = emptyList()))
        } else emptyList()) + library
        compose.runOnIdle {
            Nav.route = Route.Home
            val config = RommConfig(enabled = true, server = "https://fixture.invalid", token = "synthetic-token")
            state(RommSettingsState, "config", config)
            state(RommHome, "config", config)
            state(RommHome, "platforms", listOf(remotePlatform))
            state(RommHome, "localSystems", listOf(platform))
            state(RommHome, "serverKey", serverKey)
            state(RommHome, "pages", mapOf(4L to RommHomePage(listOf(this.remote), null)))
            state(RommDownloads, "homeIndex", config to RommLocalIndex(emptyList()))
            state(Libraries, "all", libraries)
            state(Store, "meta", mapOf(local.key to GameMeta(lastPlayed = 1)))
            state(Store, "settings", Store.settings.copy(look = Store.settings.look.copy(homeLayout = "icons", gridRows = 3)))
            state(IconGridStore, "config", IconGridConfig(folders = listOf(HomeFolder("fixture-folder", platform.title, system = platform.id))))
            assertTrue("Fixture must map into local platform: ${RommHome.systems.keys}", platform.id in RommHome.systems)
            FocusMemory.remember(Route.Home.key, HomeExtras.RESUME)
        }
        compose.setContent {
            TandemTheme {
                val kept = remember { KeptLayer().apply { dormant = false } }
                CompositionLocalProvider(LocalLayer provides kept) { IconGridHome(libraries) }
                RommDetailsHost()
            }
        }
        compose.waitForIdle()
        if (far) {
            compose.runOnIdle { assertTrue(PageFocus.request(Route.Home.key, "s:before-1")) }
            // Real sideways controller movement, without a focusTick that could hide a stale Home target.
            var reached = false
            repeat(30) {
                compose.runOnIdle { reached = FocusMemory.get(Route.Home.key) == "s:${platform.id}" }
                if (!reached) {
                    InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
                    compose.waitForIdle()
                }
            }
            assertTrue("Controller must reach the later platform, got ${FocusMemory.get(Route.Home.key)}", reached)
        } else compose.runOnIdle { assertTrue(PageFocus.request(Route.Home.key, "s:${platform.id}")) }
        compose.runOnIdle { SystemFolders.open(platform.id) }
        compose.waitForIdle()
        val folderRoute = IconGrid.folderRoute("fixture-folder")
        val gameKey = if (remote) "romm-game:$serverKey:4:9" else "game:${local.key}"
        compose.runOnIdle {
            assertTrue("Remote fixture must be in the folder catalogue", RommHome.tiles(platform.id, Palette.Sky).any { it.key == "romm-game:$serverKey:4:9" })
        }
        // Navigate like a controller. Bumping focusTick to select a game would also refresh the hidden
        // Home target, masking the stale-target handoff that this test is meant to catch.
        if (remote) InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(gameKey, FocusMemory.get(folderRoute)) }
        if (details) {
            compose.runOnIdle { RommDetails.open(remotePlatform, this.remote) }
            compose.waitForIdle()
            back()
        }
        back()
        compose.runOnIdle {
            assertNull(IconGrid.openFolder)
            assertEquals("s:${platform.id}", FocusMemory.get(Route.Home.key))
            assertTrue("Actual Home selection was ${Selection.current.javaClass.simpleName}", Selection.current is Selected.System)
        }
    }

    private fun back() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
    }
}
