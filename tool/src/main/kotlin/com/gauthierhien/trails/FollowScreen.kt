package com.gauthierhien.trails

import android.Manifest
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.text.style.TextAlign
import com.gauthierhien.trails.follow.FollowMemory
import com.gauthierhien.trails.follow.Course
import com.gauthierhien.trails.follow.Fix
import com.gauthierhien.trails.follow.LocationFeed
import com.gauthierhien.trails.follow.Snap
import com.gauthierhien.trails.follow.Snapper
import com.gauthierhien.trails.follow.remaining
import com.gauthierhien.trails.render.MapMarker
import com.gauthierhien.trails.render.MapTiles
import com.gauthierhien.trails.render.MapView
import com.gauthierhien.trails.render.ProfileView
import com.gauthierhien.trails.render.MapViewState
import com.gauthierhien.trails.render.Mercator
import com.gauthierhien.trails.render.TrackOverlay
import com.gauthierhien.trails.store.TrackStore
import com.gauthierhien.trails.track.TrackProfile
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.checkPermission
import com.thelightphone.sdk.rememberPermissionRequestLauncher
import com.thelightphone.sdk.shared.LightServiceMethod
import com.thelightphone.sdk.shared.asKotlinResult
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Follow: the map centred on the walker, with the distance and climb left. The GPS only runs
 * while this screen is showing and the screen is on; switching the screen off pauses it.
 */
class FollowScreen(sealedActivity: SealedLightActivity, private val trackId: String) :
    SimpleLightScreen<Unit>(sealedActivity) {

    private enum class Access { Unknown, Granted, Missing }

    private val store by lazy { TrackStore.get(lightContext.fileShare, lightContext.filesDir) }
    private val memory by lazy { FollowMemory(lightContext.filesDir) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val feed = LocationFeed(scope)
    private val mapState = MapViewState().apply { zoom = FOLLOW_ZOOM; framed = true }
    private val shown = mutableIntStateOf(0)
    private var access by mutableStateOf(Access.Unknown)
    private var visible = false

    private var permissionWatch: Job? = null

    override fun willShow() {
        visible = true
        shown.intValue++
        // Checked again every 2 s while missing, so Follow starts by itself once the user allows it.
        permissionWatch?.cancel()
        permissionWatch = scope.launch {
            while (visible) {
                access = if (hasPermission()) Access.Granted else Access.Missing
                if (access == Access.Granted) { feed.start(); break }
                delay(2_000)
            }
        }
    }

    private fun pause() { visible = false; permissionWatch?.cancel(); feed.stop() }
    override fun willHide() = pause()
    override fun onAppPause() = pause()
    override fun onScreenDestroy() { feed.stop(); scope.cancel() }

    private suspend fun hasPermission() =
        checkPermission(Manifest.permission.ACCESS_FINE_LOCATION).asKotlinResult
            .map { it.permissionResult == LightServiceMethod.GetPermission.Result.Granted }
            .getOrDefault(false)

    @Composable
    override fun Content() {
        val tracks by store.tracks.collectAsState()
        val entry = tracks.firstOrNull { it.id == trackId }
        val reversed = entry?.reversed == true
        var profile by remember { mutableStateOf<TrackProfile?>(null) }
        LaunchedEffect(trackId) { profile = store.profile(trackId); profileCache = profile }
        val overlay = remember(profile, reversed) { profile?.let { TrackOverlay(it, reversed) } }
        val snapper = remember(profile, reversed) {
            profile?.let { Snapper(it, reversed, memory.along(trackId, reversed)) }
        }
        val fix by feed.fix.collectAsState()
        var snap by remember { mutableStateOf<Snap?>(null) }
        var following by remember { mutableStateOf(true) }
        // Heading up: the map turns to the walking direction (from GPS movement; there's no compass).
        var headingUp by remember { mutableStateOf(false) }
        val course = remember { Course() }
        // Tapping the stats line switches between the map and the elevation profile; GPS keeps running.
        var showProfile by remember { mutableStateOf(false) }
        val keepOn = remember { TrailsSettings(lightContext.filesDir).keepScreenOn }
        // Wakes only when the fix's state can change: the moment a fresh fix goes stale, then
        // to age the "GPS fix 40s old" text. A steady stream of fixes never needs it.
        var now by remember { mutableStateOf(System.currentTimeMillis()) }
        LaunchedEffect(fix) {
            now = System.currentTimeMillis()
            val f = fix ?: return@LaunchedEffect
            val staleAt = f.timeMs + Fix.MAX_AGE_MS + 1
            if (staleAt > now) delay(staleAt - now)
            while (true) {
                now = System.currentTimeMillis()
                delay(if (now - f.timeMs < 120_000) 5_000 else 60_000)
            }
        }
        val launcher = rememberPermissionRequestLauncher(Manifest.permission.ACCESS_FINE_LOCATION)

        val usable = fix?.isUsable(now) == true
        LaunchedEffect(fix, snapper) {
            val f = fix ?: return@LaunchedEffect
            if (!f.isUsable(System.currentTimeMillis())) return@LaunchedEffect
            val s = snapper?.snap(f.lat, f.lon) ?: return@LaunchedEffect
            snap = s
            if (s.offTrackM <= Snapper.OFF_TRACK_M) memory.save(trackId, reversed, s.alongM)
        }
        LaunchedEffect(fix, following, headingUp) {
            val f = fix ?: return@LaunchedEffect
            if (f.isUsable(System.currentTimeMillis())) course.update(f.lat, f.lon)
            if (headingUp) {
                val b = course.bearing ?: snap?.let { trackBearing(it, reversed) }
                if (b != null) mapState.bearing = b
            }
            if (following) {
                mapState.centerX = Mercator.x(f.lon)
                mapState.centerY = Mercator.y(f.lat)
                mapState.framed = true
            }
        }
        // Until the first fix, show the track where the walk resumes, or where it starts.
        LaunchedEffect(overlay) {
            val o = overlay ?: return@LaunchedEffect
            val p = profile ?: return@LaunchedEffect
            if (fix != null) return@LaunchedEffect
            val along = memory.along(trackId, reversed) ?: if (reversed) p.distanceM.toDouble() else 0.0
            val i = p.cumDistM.indexOfFirst { it >= along }.let { if (it < 0) p.size - 1 else it }
            mapState.centerX = o.x[i]
            mapState.centerY = o.y[i]
            mapState.framed = true
        }

        TrailsScaffold {
            LightTopBar(
                leftButton = LightBarButton.LightIcon(LightIcons.BACK, onClick = { goBack() }),
                center = LightTopBarCenter.Text(entry?.name ?: ""),
            )
            Box(Modifier.fillMaxWidth().weight(1f).then(if (keepOn) Modifier.keepScreenOn() else Modifier)) {
                val pr = profile
                if (showProfile && pr != null) {
                    val walked = snap?.takeIf { it.offTrackM <= Snapper.OFF_TRACK_M }?.let { snapper?.walked(it.alongM) }
                    ProfileView(pr, reversed, walked, Modifier.fillMaxSize())
                } else if (overlay != null) {
                    MapView(
                        mapState, MapTiles.cache(lightContext.filesDir), overlay, Modifier.fillMaxSize(),
                        marker = fix?.let { MapMarker(Mercator.x(it.lon), Mercator.y(it.lat), usable) },
                        zoomAroundCenter = following,
                        onUserMove = { following = false },
                        onUserRotate = { headingUp = false },
                        showCompass = headingUp,
                        onCompass = { headingUp = false; mapState.northUp() },
                    )
                }
                if (!showProfile) LightText(
                    MAP_CREDIT,
                    LightTextVariant.Superfine,
                    lighten = true,
                    modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 0.5f.gridUnitsAsDp()),
                )
            }
            val p = profile
            val line = when {
                access == Access.Missing -> "Allow location to follow the track."
                fix == null -> "Waiting for GPS…"
                snap == null || p == null -> if (usable) "Finding the track…" else "Waiting for a precise fix…"
                snap!!.offTrackM > Snapper.OFF_TRACK_M -> "${Format.distance(snap!!.offTrackM)} off track"
                else -> {
                    val (left, climb) = p.remaining(snap!!, reversed)
                    Format.remaining(left, climb, entry?.hasElevation == true, entry?.elevationEstimated == true)
                }
            }
            LightText(
                line,
                LightTextVariant.Copy,
                align = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().lightClickable { showProfile = !showProfile }
                    .padding(top = 1f.gridUnitsAsDp()),
            )
            val status = when {
                access == Access.Missing -> null
                fix != null && !usable -> Format.fixStatus(fix!!, now)
                else -> null
            }
            LightText(
                status ?: "",
                LightTextVariant.Superfine,
                lighten = true,
                align = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 0.5f.gridUnitsAsDp()),
            )
            LightBottomBar(
                if (access == Access.Missing) {
                    listOf(LightBarButton.Text("ALLOW", onClick = { launcher?.launch() }))
                } else {
                    listOf(
                        LightBarButton.LightIcon(
                            if (headingUp) LightIcons.DIRECTIONS_STRAIGHT else LightIcons.ROTATE,
                            contentDescription = if (headingUp) "North up" else "Heading up",
                            onClick = {
                                headingUp = !headingUp
                                if (headingUp) {
                                    (course.bearing ?: snap?.let { trackBearing(it, reversed) })?.let { mapState.bearing = it }
                                } else {
                                    mapState.bearing = 0.0
                                }
                            },
                        ),
                        LightBarButton.Text("OVERVIEW", onClick = { goBack() }),
                        LightBarButton.LightIcon(LightIcons.CROSSHAIR, contentDescription = "Follow my position", onClick = {
                            following = true
                            fix?.let { mapState.centerX = Mercator.x(it.lon); mapState.centerY = Mercator.y(it.lat) }
                        }),
                    )
                },
            )
        }
    }

    /** Direction of the track where the walker is, the way it's walked: the heading until GPS gives one. */
    private fun trackBearing(snap: Snap, reversed: Boolean): Double? {
        val p = profileCache ?: return null
        val i = snap.index.coerceIn(0, p.size - 2)
        val b = Course.bearing(p.lat[i], p.lon[i], p.lat[i + 1], p.lon[i + 1])
        return if (reversed) b + Math.PI else b
    }

    private var profileCache: TrackProfile? = null

    companion object {
        const val FOLLOW_ZOOM = 15.5
    }
}
