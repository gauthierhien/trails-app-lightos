package com.gauthierhien.trails

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import com.gauthierhien.trails.store.TrackStore
import com.gauthierhien.trails.track.Geo
import com.gauthierhien.trails.track.TrackProfile
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import kotlin.math.min

/**
 * Overview of one track ([trackId]) or of all of them (null). For now the tracks are drawn on a
 * blank background; the offline map comes with GAU-546.
 */
class MapScreen(sealedActivity: SealedLightActivity, private val trackId: String?) :
    SimpleLightScreen<Unit>(sealedActivity) {

    private val store by lazy { TrackStore.get(lightContext.fileShare, lightContext.filesDir) }
    private val shown = mutableIntStateOf(0)

    override fun willShow() {
        shown.intValue++
    }

    @Composable
    override fun Content() {
        val tracks by store.tracks.collectAsState()
        val entry = trackId?.let { id -> tracks.firstOrNull { it.id == id } }
        var profiles by remember { mutableStateOf<List<TrackProfile>?>(null) }
        LaunchedEffect(trackId, tracks) {
            val ids = if (trackId != null) listOf(trackId) else tracks.filter { it.error == null }.map { it.id }
            profiles = ids.mapNotNull { store.profile(it) }
        }
        var mapReady by remember { mutableStateOf(false) }
        LaunchedEffect(trackId, shown.intValue) {
            mapReady = trackId != null && MapDownloads.coverage(store, lightContext.filesDir, trackId)?.complete == true
        }
        // The track was deleted (here or from the Tool Manager) while this screen was open.
        LaunchedEffect(entry, trackId) { if (trackId != null && entry == null && tracks.isNotEmpty()) goBack() }

        TrailsScaffold {
            LightTopBar(
                leftButton = LightBarButton.LightIcon(LightIcons.BACK, onClick = { goBack() }),
                center = LightTopBarCenter.Text(entry?.name ?: "All tracks"),
                rightButton = entry?.let { track ->
                    LightBarButton.LightIcon(LightIcons.TRASH, onClick = {
                        navigateTo({ DeleteTrackScreen(it, track.id, track.name) })
                    })
                },
            )
            Box(Modifier.fillMaxWidth().weight(1f).padding(1f.gridUnitsAsDp())) {
                profiles?.let { TrackShapes(it) }
            }
            if (entry != null) {
                LightText(
                    Format.summary(entry.distanceM, entry.gainM, entry.hasElevation, entry.durationS),
                    LightTextVariant.Copy,
                    align = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 1f.gridUnitsAsDp()),
                )
                LightBottomBar(
                    listOf(
                        LightBarButton.LightIcon(
                            if (mapReady) LightIcons.DOWNLOADED_ARROW else LightIcons.DOWNLOAD_ARROW,
                            onClick = { navigateTo({ DownloadScreen(it, entry.id) }) },
                        ),
                    ),
                )
            }
        }
    }
}

@Composable
private fun TrackShapes(profiles: List<TrackProfile>) {
    val color = LightThemeTokens.colors.content
    Canvas(Modifier.fillMaxSize()) {
        if (profiles.isEmpty()) return@Canvas
        val minLat = profiles.minOf { it.lat.min() }
        val maxLat = profiles.maxOf { it.lat.max() }
        val minLon = profiles.minOf { it.lon.min() }
        val maxLon = profiles.maxOf { it.lon.max() }
        val (mx, my) = Geo.metresPerDegree((minLat + maxLat) / 2)
        val widthM = ((maxLon - minLon) * mx).coerceAtLeast(1.0)
        val heightM = ((maxLat - minLat) * my).coerceAtLeast(1.0)
        val scale = min(size.width / widthM, size.height / heightM)
        val offsetX = (size.width - widthM * scale) / 2
        val offsetY = (size.height - heightM * scale) / 2
        profiles.forEach { p ->
            val path = Path()
            for (i in 0 until p.size) {
                val x = (offsetX + (p.lon[i] - minLon) * mx * scale).toFloat()
                val y = (offsetY + (maxLat - p.lat[i]) * my * scale).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
