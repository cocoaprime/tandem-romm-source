package io.github.zahakj.tandem.ui

import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zahakj.tandem.data.HomeFolder
import io.github.zahakj.tandem.data.IconGridConfig
import io.github.zahakj.tandem.data.IconGridStore
import org.junit.After
import org.junit.Rule
import org.junit.Test

/** Real Compose focus and animated popup disposal, using synthetic tiles and no server or game files. */
class FolderFocusTransitionTest {
    @get:Rule val compose = createComposeRule()
    private val platform = "s:fixture"
    private val folder = HomeFolder("focus-fixture", "Fixture", system = "fixture")
    private val events = mutableListOf<String>()
    private var previous = IconGridStore.config

    @After fun restore() {
        compose.runOnIdle {
            IconGrid.openFolder = null
            IconGridStore.update { previous }
            FocusMemory.forget(Route.Home.key)
            FocusMemory.forget(IconGrid.folderRoute(folder.id))
        }
    }

    @Test fun localTileReturnsToPlatform() = returnsToPlatform(remote = false)
    @Test fun disappearingRemoteTileReturnsToPlatform() = returnsToPlatform(remote = true)
    @Test fun incidentalFocusDuringRemoteCloseCannotReplaceReturnPlatform() = returnsToPlatform(remote = true, incidental = true)
    @Test fun returnWaitsForLazyPlatformToBeComposed() = returnsToPlatform(remote = true, incidental = true, delayed = true)
    @Test fun firstPlatformCannotReplaceReturnWhenThereIsNoContinueCard() = returnsToPlatform(remote = true, incidental = true, continueCard = false)

    private fun returnsToPlatform(remote: Boolean, incidental: Boolean = false, delayed: Boolean = false, continueCard: Boolean = true) {
        val fallback = FocusRequester()
        val fallbackKey = if (continueCard) HomeExtras.RESUME else "s:first"
        var platformComposed by mutableStateOf(true)
        compose.runOnIdle {
            previous = IconGridStore.config
            IconGridStore.update { IconGridConfig(folders = listOf(folder)) }
            FocusMemory.remember(Route.Home.key, fallbackKey)
        }
        compose.setContent {
            val kept = remember { KeptLayer().apply { dormant = false } }
            CompositionLocalProvider(LocalLayer provides kept) {
                val target = rememberFocusTarget(Route.Home.key, listOf(fallbackKey, platform))
                LaunchedEffect(platformComposed) {
                    if (!platformComposed) {
                        repeat(3) { withFrameNanos { } }
                        platformComposed = true
                    }
                }
                Column {
                    Tile(Route.Home.key, fallbackKey, target, Modifier.focusRequester(fallback))
                    if (platformComposed) Tile(Route.Home.key, platform, target)
                }
                val open = IconGrid.openFolder != null
                PanelGuard(open)
                OverlayPanel(open, onClose = {
                    SystemFolders.back()
                    if (delayed) platformComposed = false
                    // Android may focus an underlying item when a focused lazy popup item disappears.
                    // Force that event before the next frame so the handoff cannot depend on event order.
                    if (incidental) fallback.requestFocus()
                }) {
                    Column {
                        // Like the catalogue: local games survive close; the active remote system does not.
                        if (!remote || open) Tile(IconGrid.folderRoute(folder.id), "game", "game")
                    }
                }
            }
        }
        compose.onNodeWithTag(fallbackKey).assertIsFocused()
        compose.onNodeWithTag(platform).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag(platform).assertIsFocused()
        compose.runOnIdle { IconGrid.openFolder = folder.id }
        compose.onNodeWithTag("game").assertIsFocused()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        compose.onNodeWithTag(platform).assertIsFocused()
        compose.runOnIdle {
            check(FocusMemory.get(Route.Home.key) == platform) { events.joinToString() }
        }
        // A completed return must not pin the cursor; the next deliberate selection can move normally.
        compose.onNodeWithTag(fallbackKey).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag(fallbackKey).assertIsFocused()
        compose.runOnIdle { check(FocusMemory.get(Route.Home.key) == fallbackKey) }
    }

    @Composable private fun Tile(route: String, key: String, target: String?, modifier: Modifier = Modifier) {
        Box(modifier.size(100.dp).testTag(key).takesFocus(route, key, key == target)
            .onFocusChanged { if (it.isFocused) events += "$route/$key" }.focusable())
    }
}
