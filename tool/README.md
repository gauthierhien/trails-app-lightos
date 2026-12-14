# Trails for LightOS

GPX tracks on an offline topographic map, for the Light Phone III.

- Add `.gpx` files from the Tool Manager on your computer. Trails lists them with distance, D+ and an estimated walking time.
- **Overview** shows the whole track on a black and white topo map: paths, roads, water, contour lines, peaks, place names and the track's waypoints.
- **Follow** centres the map on your position and shows the distance and D+ left. It works on loops and out-and-backs, and in reverse. Heading up turns the map with your walking direction, worked out from the GPS (the phone has no compass for tools).
- Turn the map with two fingers, or drag two fingers up or down to tilt it and see towards the horizon. The compass button brings back north up and a flat map.
- Tap the stats line to see the elevation profile, with your position on it in Follow.
- Maps are downloaded once, on Wi-Fi, for a band of about 2 km around each track. After that everything works in airplane mode.
- Settings: keep the screen on in Follow, see and clear stored maps.

## What leaves the phone

Nothing, except map downloads you start yourself.

- A download asks `tiles.openfreemap.org` (vector tiles) and `s3.amazonaws.com/elevation-tiles-prod` (elevation) for the tiles around a track. Those servers can therefore see roughly where your tracks are.
- Tracks, positions and settings never leave the phone. There are no analytics and no tracking.
- The GPS only runs while Follow is on screen, and stops when the screen turns off.

## Map sources and terms

- Map data © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors, under the Open Database License.
- Vector tiles by [OpenFreeMap](https://openfreemap.org), in the [OpenMapTiles](https://openmaptiles.org) schema. Trails follows OpenFreeMap's terms for offline use: downloads are started by the user, capped at 3,000 tiles and 50 MB per run, with at most 4 parallel requests and a User-Agent naming the tool.
- Elevation from [Terrain Tiles](https://registry.opendata.aws/terrain-tiles/) on AWS Open Data. Their full attribution list is shown in the tool's About screen.

The attributions are always visible on the map and in About.

## Built with

The [Light SDK](https://github.com/lightphone/light-sdk). This repository is a fork of it and the tool lives in `tool/`. Maps are drawn by hand on a Compose canvas: the vector tile decoder, contour lines and renderer are in `tool/src/main/kotlin/`. See [AGENTS.md](../AGENTS.md) for build and test commands.

## License

MIT, see [LICENSE](LICENSE).
