package com.gauthierhien.trails

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import com.gauthierhien.trails.MapDownloads.State
import com.gauthierhien.trails.corridor.DownloadOutcome
import com.gauthierhien.trails.store.TrackStore
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightProgressBar
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import kotlinx.coroutines.launch

const val MAP_ATTRIBUTION = "Map data © OpenStreetMap contributors · OpenFreeMap · OpenMapTiles · Terrain Tiles"

/** Downloads, continues or removes the offline map around one track. */
class DownloadScreen(sealedActivity: SealedLightActivity, private val trackId: String) :
    SimpleLightScreen<Unit>(sealedActivity) {

    private val store by lazy { TrackStore.get(lightContext.fileShare, lightContext.filesDir) }
    private val shown = mutableIntStateOf(0)

    override fun willShow() {
        shown.intValue++
    }

    @Composable
    override fun Content() {
        val tracks by store.tracks.collectAsState()
        val entry = tracks.firstOrNull { it.id == trackId }
        val download by MapDownloads.state.collectAsState()
        val network by remember { lightContext.connectivity.observeNetworkStatus() }
            .collectAsState(lightContext.connectivity.currentStatus)
        val scope = rememberCoroutineScope()
        var coverage by remember { mutableStateOf<Coverage?>(null) }
        var removing by remember { mutableStateOf(false) }

        val running = (download as? State.Running)?.takeIf { it.trackId == trackId }
        val finished = (download as? State.Finished)?.takeIf { it.trackId == trackId }
        val busyElsewhere = download is State.Running && running == null

        // Recount what's on the phone when the screen shows and whenever a download ends.
        LaunchedEffect(shown.intValue, running == null, removing) {
            if (running == null && !removing) coverage = MapDownloads.coverage(store, lightContext.filesDir, trackId)
        }
        LaunchedEffect(entry, tracks) { if (entry == null && tracks.isNotEmpty()) goBack() }

        val c = coverage
        val freeBytes = lightContext.filesDir.usableSpace
        val enoughSpace = c == null || freeBytes > c.nextBytesEstimate * 2 + 50_000_000L

        TrailsScaffold {
            LightTopBar(
                leftButton = LightBarButton.LightIcon(LightIcons.BACK, onClick = { goBack() }),
                center = LightTopBarCenter.Text("Offline map"),
            )
            Column(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = 1f.gridUnitsAsDp())
                    .then(if (running != null) Modifier.keepScreenOn() else Modifier),
            ) {
                Line(entry?.name.orEmpty())
                when {
                    removing -> Line("Removing map…", lighten = true)
                    running != null -> {
                        val p = running.progress
                        Box(Modifier.fillMaxWidth().padding(vertical = 1f.gridUnitsAsDp())) {
                            LightProgressBar(LightThemeTokens.colors, if (p == null || p.toFetch == 0) 0f else p.fetched / p.toFetch.toFloat())
                        }
                        Line(if (p == null) "Starting…" else "${p.fetched} of ${p.toFetch} tiles · ${Format.megabytes(p.bytes)}", lighten = true)
                        Line("The screen stays on until the download ends.", lighten = true)
                    }
                    c == null -> Line("Checking…", lighten = true)
                    c.complete -> {
                        Line("Map ready, works offline.")
                        Line("${Format.megabytes(c.storedBytes)} on this phone.", lighten = true)
                    }
                    else -> {
                        if (c.readyToM > 0) Line("Map ready to km ${Format.km(c.readyToM)} of ${Format.km(c.plan.lengthM)}.")
                        finished?.outcome?.let { o ->
                            when (o) {
                                is DownloadOutcome.Failed -> Line("Download stopped: ${Format.failure(o.reason)}", lighten = true)
                                is DownloadOutcome.Capped -> Line("Each download is limited by the map server. Continue for the rest.", lighten = true)
                                DownloadOutcome.Complete -> {}
                            }
                        }
                        Line(
                            (if (c.nextTiles < c.missing.size) "Next part: " else "To download: ") +
                                "${c.nextTiles} tiles, about ${Format.megabytes(c.nextBytesEstimate)}.",
                            lighten = true,
                        )
                        when {
                            !network.isConnected -> Line("No connection. Connect to Wi-Fi to download.", lighten = true)
                            network.isMetered -> Line("You're on mobile data.", lighten = true)
                            !enoughSpace -> Line("Not enough space on the phone.", lighten = true)
                            busyElsewhere -> Line("Another map is downloading.", lighten = true)
                        }
                    }
                }
            }
            LightText(
                MAP_ATTRIBUTION,
                LightTextVariant.Fine,
                lighten = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp(), vertical = 0.5f.gridUnitsAsDp()),
            )

            val canStart = c != null && !c.complete && running == null && !busyElsewhere && !removing &&
                network.isConnected && enoughSpace
            val buttons = buildList {
                if (running != null) add(LightBarButton.Text("STOP", onClick = { MapDownloads.stop(lightContext) }))
                if (canStart) {
                    val label = when {
                        network.isMetered -> "USE MOBILE DATA"
                        c!!.readyToM > 0 || c.storedBytes > 0 -> "CONTINUE"
                        else -> "DOWNLOAD"
                    }
                    add(LightBarButton.Text(label, onClick = { MapDownloads.start(lightContext, trackId) }))
                }
                if (running == null && !removing && c != null && c.storedBytes > 0) {
                    add(LightBarButton.Text("REMOVE", onClick = {
                        removing = true
                        scope.launch {
                            MapDownloads.removeMap(store, lightContext.filesDir, trackId)
                            removing = false
                        }
                    }))
                }
            }
            if (buttons.isNotEmpty()) LightBottomBar(buttons)
        }
    }
}

@Composable
private fun Line(text: String, lighten: Boolean = false) {
    LightText(
        text,
        LightTextVariant.Copy,
        lighten = lighten,
        modifier = Modifier.fillMaxWidth().padding(vertical = 0.5f.gridUnitsAsDp()),
    )
}
