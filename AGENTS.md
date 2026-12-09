# Trails for LightOS

This repo is a clone of [lightphone/light-sdk](https://github.com/lightphone/light-sdk) (remote `upstream`). Trails lives only in `tool/` (`com.gauthierhien.trails`); everything else is the SDK and stays untouched so `git pull upstream main` keeps working. Always pass `-R gauthierhien/trails-app-lightos` to `gh` (plain `gh` resolves to upstream).

Plan: `~/.claude/plans/le-projet-countdowns-aura-giggly-origami-of-80ff3e09-7a81-46e5-8bfb-7cb5c0dcd481.md`. Linear project: "Trails App LightOS".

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

Fake GPS on the emulator: `adb forward tcp:8090 tcp:8090`, then `curl -X POST "http://localhost:8090/location/current?latitude=..&longitude=.."`.

Light Phone III (USB cable, developer mode on, Tool Manager open, keys from `device/` uploaded under Developer): `./gradlew :tool:assembleDebug && python3 tool/scripts/upload_tool.py http://lightphone-4422.local:54448 device/auth-key.txt`. `device/` is git-excluded; never commit the auth key.

Shut the emulator down when done (`adb emu kill`).

## SDK constraints that shape the code

- No map library is allowed (dependency allowlist): the map is drawn by hand in a Compose `Canvas`.
- No `getSystemService`: no sensors, no compass, no background service. GPS only through `callRemoteServiceMethod(RequestLocationUpdates / GetCurrentLocation / ReleaseLocationUpdates)`, which gives lat, lon, accuracy, time: no altitude, heading or speed.
- GPS is only on while the map is shown in Follow mode (screen off = pause). Release the lease in `finally`.

## Data

- `files/shared/tracks/`: the user's .gpx files, uploaded through the Tool Manager (backed up). A Tool Manager `path` must be one segment: `trails/tracks` fails with "invalid path".
- `files/shared/trails/index.json`: track list with stats and map state, through `LightFileShare`.
- `filesDir/tiles/`: offline map corridor (OpenFreeMap vector tiles, AWS Terrain Tiles), downloaded once on Wi-Fi, not backed up.

## Rules

- LightOS components first (`com.thelightphone.sdk.ui`), black and white, no animations, English UI.
- Map attribution always visible: OpenStreetMap contributors, OpenFreeMap, OpenMapTiles, Terrain Tiles.
- OpenFreeMap limits: at most 3,000 tiles and 50 MB per download, 4 parallel requests, unique User-Agent.
- The repo stays private until submission to tools.thelightphone.com; publishing steps need Gauthier's OK.
