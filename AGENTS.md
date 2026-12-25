# Trails for LightOS

This repo is a clone of [lightphone/light-sdk](https://github.com/lightphone/light-sdk) (remote `upstream`). Trails lives only in `tool/` (`com.gauthierhien.trails`); everything else is the SDK and stays untouched so `git pull upstream main` keeps working. Always pass `-R gauthierhien/trails-app-lightos` to `gh` (plain `gh` resolves to upstream).

`README.md` (with `screenshots/`) presents the tool and is ours: keep our version on upstream merges.

Plan (v2, 2026-12-09): `~/.claude/plans/users-gauthier-claude-plans-l-buzzing-leaf-of-17e12e41-b7b5-4d36-83e6-476bb57b5be8.md`. It replaces the earlier `le-projet-countdowns-…` plan; where the two differ, v2 wins. Linear project: "Trails App LightOS" (one ticket per lot, GAU-543 to GAU-552, plus the LP3 spikes ticket).

## Build and test (command line, no Android Studio)

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 17) ANDROID_HOME=$HOME/Library/Android/sdk
./gradlew :tool:testDebugUnitTest :tool:assembleDebug
```

Emulator: AVD `LP3` (1080 x 1240, API 34, google_apis, no Play Store).

```bash
$ANDROID_HOME/emulator/emulator -avd LP3 -no-audio -no-snapshot-save &
$ANDROID_HOME/platform-tools/adb install -r tool/build/outputs/apk/debug/tool-debug.apk
```

The `LP3` AVD image is `dev-keys`, so the LightOS emulator server (`sdk/emulator`) cannot be installed as a system app there (docs/system_app needs a `test-keys` image): permissions and location calls fail on it, so test Follow on the phone. With a test-keys AVD running that server, `tool/scripts/fake_walk.py` replays a GPX. Fake GPS on the emulator: `adb forward tcp:8090 tcp:8090`, then `curl -X POST "http://localhost:8090/location/current?latitude=..&longitude=.."`. It answers 409 while no tool holds a location lease, and accuracy defaults to 0.0.

Light Phone III (USB cable, developer mode on, Tool Manager open, keys from `device/` uploaded under Developer): `./gradlew :tool:assembleDebug && python3 tool/scripts/upload_tool.py http://lightphone-4422.local:54448 device/auth-key.txt`. `device/` is git-excluded; never commit the auth key.

Shut the emulator down when done (`adb emu kill`). Measure performance and battery on the release build (R8), not debug.

## SDK constraints that shape the code

- No map library and no protobuf runtime worth using (dependency allowlist): the map is drawn by hand in a Compose `Canvas`, from a hand-written Mapbox Vector Tile decoder.
- No `getSystemService`: no sensors, no compass. GPS only through `callRemoteServiceMethod(RequestLocationUpdates / GetCurrentLocation / ReleaseLocationUpdates)`: polling only, a lease to renew every 20 s, and a fix made of lat, lon, accuracy, time. No altitude, heading or speed.
- GPS is only on while the map is shown in Follow mode (screen off = pause). Nothing in the SDK stops the polling for us: stop it in `willHide` and `onAppPause`, start it idempotently in `willShow` (which also fires on every resume), release the lease in `finally` under `NonCancellable`.
- Wi-Fi is detectable: `lightContext.connectivity` gives `NetworkStatus(isConnected, isWifi, isMetered)`.
- `Modifier.keepScreenOn()` works on the LP3 (GAU-558).
- Screen off: LightOS freezes the tool's process (no coroutine runs) unless a `LightJob` is running, and location answers `NoPermission` whenever the tool isn't in front. Location also needs the runtime request (`checkPermission` + `rememberPermissionRequestLauncher`), not just the manifest. First fixes can be stale (`accuracyMeters=-1`, or months old): filter on age and accuracy. Standing still, fixes jump 20 to 40 m.
- Keys: the scroll wheel arrives as `KEYCODE_WHEEL_CW` (318) / `KEYCODE_WHEEL_CCW` (317), one pair per notch; side keys as volume up/down.
- Map downloads run in the `@LightJob` `trails-map-download` (`MapDownloads.kt`), enqueued only from the Download screen's button. `LightWork.enqueue` replaces a running job (one download at a time), and the job never returns `Retry` (see Rules).
- Tool Manager files can be read from the Mac for debugging: `GET /api/files/com.gauthierhien.trails.lightfileprovider/<folder>` lists, `GET /api/data/com.gauthierhien.trails.lightfileprovider/<folder>/<file>` downloads, signed like `upload_tool.py`.
- `lightClickable` is tap only: no long-press. No list-row, dialog or toggle component; confirmations are their own screen (`DeleteTrackScreen`).
- The phone's theme is not exposed to tools (`LightThemeController` always starts Dark): Trails keeps its own Dark / Light setting.
- Tests are plain JVM tests with `kotlin.test`. Robolectric and kxml2 are refused (the plugin checks test dependencies too), and `X::class.java.getResource(..)` trips the reflection ban: read fixtures with `File("src/test/resources/..")`. Keep `gpx`, `track`, `geo`, `corridor`, `mvt`, `dem` and `follow` free of `android.*` imports so they stay testable.

## Data

- `files/shared/tracks/`: the user's .gpx files, uploaded through the Tool Manager (backed up). A Tool Manager `path` must be one segment: `trails/tracks` fails with "invalid path".
- `files/shared/trails/index.json`: track list with stats, through `LightFileShare`. It is a cache rebuilt from the .gpx files, not a source of truth.
- `filesDir/tracks-cache/<id>.trk`: simplified track with cumulative distance, climb and descent.
- `filesDir/tiles/omt/{z}/{x}/{y}.pbf.gz` (OpenFreeMap vector tiles at z8, z11 and z14) and `filesDir/tiles/dem/12/{x}/{y}.png` (AWS Terrain Tiles): the offline corridor around each track, shared between tracks, not backed up. "Map ready" is derived from the tiles present, not stored per track.

## Rules

- LightOS components first (`com.thelightphone.sdk.ui`), no animations, English UI. Leave the scroll wheel to the system: LightOS changes brightness with it even when the tool handles the key, so don't map it to app actions. Bar button labels in CAPS (`DOWNLOAD`, `REMOVE`), like the SDK's own (`ALLOW`, `CANCEL`).
- LightOS shows everything in greyscale (except the Camera tool), so colours are free but only their luminance shows: design the map in grey levels and check contrast in greyscale.
- The map is a bonus, never a prerequisite: track, position and remaining distance must work with no tiles at all.
- Map attribution always visible: OpenStreetMap contributors, OpenFreeMap, OpenMapTiles, Terrain Tiles.
- OpenFreeMap terms: every offline download is started by the user, never automatically (not from `onToolManagerDataUpdate()`, not from a retried job). Each one is at most 3,000 tiles (all zooms together) and 50 MB, with at most 4 parallel requests and a unique User-Agent. Longer routes continue with another user-started download.
- Tile hosts and the User-Agent live in one file, `corridor/TileSources.kt`.
- The repo stays private until submission to tools.thelightphone.com; publishing steps need Gauthier's OK.
