# RoMM Home refresh after sleep (0.9.2)

Home previously retained platform and game pages until a configuration change or
process restart. Version 0.9.2 invalidates that catalogue once after an observed
sleep/wake cycle. There is no timer or continuous polling.

## Trigger and duplicate suppression

`romm/RommWakeRefresh.kt` registers one process-wide Android display listener and
one screen broadcast receiver, started by `TandemApplication.onCreate()`.

- `ACTION_SCREEN_OFF` marks the device asleep. `ACTION_SCREEN_ON` and
  `ACTION_USER_PRESENT` recheck `PowerManager.isInteractive` and the primary display.
- Changes to Android's `Display.DEFAULT_DISPLAY` also recheck the state. OFF,
  DOZE and DOZE_SUSPEND count as asleep. This covers a primary display turning
  off while a secondary display keeps the device interactive.
- Missing/unknown display state falls back to device interactivity. Secondary
  display changes alone do not trigger a refresh. The display used to host the
  library does not change which physical display is observed.
- `romm/RommWakeCycle.kt` increments a generation only on an asleep-to-awake
  transition. Both device interactivity and primary display wakefulness must
  be true. Repeated screen-on, unlock and display notifications then do nothing.
- An ordinary activity resume, navigation, screen swap or brightness change
  while awake does not trigger a refresh. Process restart already fetches a new
  catalogue through the normal initial-load path.

There is no vendor-specific hinge API. A Thor lid close/open must produce Android
screen power events or primary display power state changes for detection. A lid
mode that only hides content while leaving the primary display ON cannot be
detected by these signals. Physical Thor behaviour needs device validation.

## What is fetched

`ui/RommHome.kt` observes the wake generation in `Observe()`. A shared
`observedWake` value consumes each generation once across both displays.
When RoMM is configured, enabled and outside private mode, a new generation:

1. Increments the catalogue revision, cancels the previous connection/shortcut
   jobs and discards cached platforms, pages, cursors and shortcut metadata.
   Any open RoMM game details are closed to avoid retaining stale metadata.
2. Creates a new policy-controlled library client and runs the existing contract
   verification (`/openapi.json`) and authenticated `/api/platforms` request.
3. Reloads the first game page for the system currently being viewed through
   `Load()`. Other systems fetch fresh pages when opened. Game requests use the
   existing `/api/roms` operation, 50 records per page; More RoMM games continues
   from the new cursor. Previously loaded extra pages are not automatically
   fetched again, so the user may need to use More RoMM games again.

The revision is now Compose state and is included in `Load()`'s effect keys.
This cancels an older game-page load and restarts loading even when the refreshed
platform list has the same IDs and metadata. Revision checks prevent late old
connection, page, search or shortcut responses from populating the new catalogue.

"Once" means one catalogue invalidation/connection attempt per observed wake,
not one HTTP request for the entire library. Platforms and game pages use
separate requests. Existing artwork loading remains demand-driven.

The observer itself never accesses the network. With no Home observer composed,
the latest generation is consumed when the existing Home observer next runs.
Disabled/unconfigured RoMM and private mode make no wake requests. Existing
`RommNetworkPolicy` continues to enforce approved HTTP, HTTPS, current credentials
and private mode. Downloads are not restarted or cancelled by this refresh.

Failure uses existing connection/page error and manual retry behaviour. There is
no automatic retry loop if Wi-Fi or a VPN is not ready on wake. The old Home
catalogue has been invalidated, so a failed refresh can temporarily leave remote
platforms unavailable. Another sleep/wake is another attempt.

This affects Home and its system/search views. The separate RoMM browser keeps
its existing Refresh/Y action and separate cache; that action does not refresh Home.

## Files changed

- `app/src/main/java/io/github/zahakj/tandem/romm/RommWakeCycle.kt`: pure transition state.
- `app/src/main/java/io/github/zahakj/tandem/romm/RommWakeRefresh.kt`: Android observation.
- `app/src/main/java/io/github/zahakj/tandem/TandemApplication.kt`: starts observation once.
- `app/src/main/java/io/github/zahakj/tandem/ui/RommHome.kt`: wake invalidation and revision key.
- `app/src/test/java/io/github/zahakj/tandem/romm/RommWakeCycleTest.kt`: transition regression tests.
- `app/build.gradle.kts`: version 0.9.2, Android version code 21.
- `NOTICE.md`: dated modification attribution.
- `README.md`: user-facing behaviour summary and link to this document.
- `.gitignore`: allows only this public document within the otherwise local `docs/` directory.
- This document: behaviour and removal instructions.

No dependencies, manifest permissions, API operations or configuration fields were added.

## Removing the feature

1. Remove the `RommWakeRefresh.start(this)` call from `TandemApplication` and
   restore its class comment if desired.
2. In `RommHome`, remove `observedWake` and `val wake`, remove `wake` from the
   `Observe()` effect keys, and remove the `woke`/`observedWake` assignments.
   Change the reset condition back to `if (config != next)` and remove
   `if (woke) RommDetails.close()`.
3. Delete `RommWakeRefresh.kt`, `RommWakeCycle.kt` and `RommWakeCycleTest.kt`.
4. The mutable `revision` and its `Load()` effect key can remain as stale-request
   protection. For the exact former implementation, change it to
   `private var revision = 0` and remove `revision` from `Load()`'s effect keys.
5. Update this document and add an appropriate new modification notice. Keep
   historical attribution. Do not lower the Android version code for a release;
   a later release removing the feature must use a higher code and the same signer.

## Validation

JVM regression tests cover normal launch, repeated wake notifications, both
orders of device/display wake, primary-display-only sleep, device-only sleep,
repeated sleep cycles and a process started asleep. Existing mocked API,
transport and policy tests cover the reused requests. These tests do not prove
the Thor's hinge signals or live server behaviour.

For 0.9.2, all seven new tests passed. The full Windows JVM run completed
1,181 tests: 1,154 passed and 27 failed, with exactly the same failing methods
as the fresh 1,174-test pre-change run. The baseline includes 23 filesystem/data
tests and four existing HTTP/HTTPS loopback fixture tests (closed response
streams and a redirect/network mismatch). No tests were disabled.

Physical acceptance: add a synthetic game/platform on a test server while the
Thor sleeps, open the lid/wake it, and verify Home sees the updated platforms
and games (paging/search as needed). Check both screen arrangements, repeated
unlock notifications, ordinary background/return without sleep, disabled RoMM,
private mode and an unavailable network. Do not expect live updates while the
device remains awake: another refresh requires another sleep/wake cycle.
