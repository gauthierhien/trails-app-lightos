# Trails

GPX tracks on an offline topographic map, for the Light Phone III.

<p align="center">
  <img src="screenshots/1-list.png" width="32%" alt="The list of tracks, with distance, elevation gain and walking time">
  <img src="screenshots/2-follow-lac-blanc.png" width="32%" alt="Following a track on the tilted topographic map">
  <img src="screenshots/3-profile-lac-blanc.png" width="32%" alt="The elevation profile, with the current position">
</p>

**[Get Trails on the Light Tool Library](https://tools.thelightphone.com/tools/gauthierhien-trails)**

## What it does

- **Bring your own tracks.** Add `.gpx` files from the Tool Manager on your computer. Trails lists them with distance, elevation gain (D+) and an estimated walking time.
- **Overview.** The whole track on a black and white topo map: paths, roads, water, contour lines, peaks, place names and the track's waypoints.
- **Follow.** The map stays centered on your position and shows the distance and D+ left. It works on loops and out-and-backs, and in reverse. Heading up turns the map with your walking direction, worked out from the GPS.
- **Turn and tilt.** Turn the map with two fingers, or drag two fingers up or down to see towards the horizon. The compass button brings back north up and a flat map.
- **Elevation profile.** Tap the stats line to see it, with your position on it in Follow.
- **Works offline.** Maps are downloaded once, on Wi-Fi, for a band of about 2 km around each track. After that everything works in airplane mode.

## Privacy

Nothing leaves the phone, except map downloads you start yourself.

- A download asks `tiles.openfreemap.org` (vector tiles) and `s3.amazonaws.com/elevation-tiles-prod` (elevation) for the tiles around a track. Those servers can therefore see roughly where your tracks are.
- Tracks, positions and settings never leave the phone. There are no analytics and no tracking.
- The GPS only runs while Follow is on screen, and stops when the screen turns off.

## Map sources and terms

- Map data © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors, under the Open Database License.
- Vector tiles by [OpenFreeMap](https://openfreemap.org), in the [OpenMapTiles](https://openmaptiles.org) schema. Trails follows OpenFreeMap's terms for offline use: downloads are started by the user, capped at 3,000 tiles and 50 MB per run, with at most 4 parallel requests and a User-Agent naming the tool.
- Elevation from [Terrain Tiles](https://registry.opendata.aws/terrain-tiles/) on AWS Open Data. Their full attribution list is shown in the tool's About screen.

The attributions are always visible on the map and in About.

## Build from source

You need JDK 17 and the Android SDK, with `JAVA_HOME` and `ANDROID_HOME` set.

```bash
./gradlew :tool:testDebugUnitTest :tool:assembleDebug
```

The APK is written to `tool/build/outputs/apk/debug/`. To put it on a Light Phone III, see [sideloading](docs/sideloading).

## Built with the Light SDK

Trails is a community tool for LightOS, not made by Light. Its code is in [`tool/`](tool). The rest of this repository is the [Light SDK](https://github.com/lightphone/light-sdk) it is built against; to make your own tool, start there.

## License

MIT: see [tool/LICENSE](tool/LICENSE) for Trails and [LICENSE](LICENSE) for the Light SDK.
