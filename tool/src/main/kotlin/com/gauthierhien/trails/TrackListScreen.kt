package com.gauthierhien.trails

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.gauthierhien.trails.store.TrackEntry
import com.gauthierhien.trails.store.TrackStore
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable

@InitialScreen
class TrackListScreen(sealedActivity: SealedLightActivity) :
    SimpleLightScreen<Unit>(sealedActivity) {

    private val store by lazy { TrackStore.get(lightContext.fileShare, lightContext.filesDir) }
    private var shown = mutableIntStateOf(0)

    override fun willShow() {
        shown.intValue++
    }

    @Composable
    override fun Content() {
        val tracks by store.tracks.collectAsState()
        val scanning by store.scanning.collectAsState()
        val updates by TrailsEntryPoint.toolManagerUpdates.collectAsState()
        LaunchedEffect(shown.intValue, updates) { store.scan() }

        TrailsScaffold {
            LightTopBar(
                center = LightTopBarCenter.Text("Trails"),
                modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp()),
            )
            if (tracks.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    LightText(
                        if (scanning) "Reading tracks…" else "No tracks yet.\nAdd .gpx files from the Tool Manager.",
                        LightTextVariant.Copy,
                        lighten = true,
                        align = TextAlign.Center,
                        modifier = Modifier.align(Alignment.Center).padding(2f.gridUnitsAsDp()),
                    )
                }
            } else {
                LightScrollView(Modifier.weight(1f).padding(horizontal = 1f.gridUnitsAsDp())) {
                    tracks.forEach { TrackRow(it) }
                }
            }
            LightBottomBar(
                buildList {
                    if (tracks.isNotEmpty()) add(LightBarButton.LightIcon(LightIcons.MAP, onClick = {
                        navigateTo({ MapScreen(it, trackId = null) })
                    }))
                    add(LightBarButton.LightIcon(LightIcons.SETTINGS, contentDescription = "Settings", onClick = {
                        navigateTo({ SettingsScreen(it) })
                    }))
                },
            )
        }
    }

    @Composable
    private fun TrackRow(track: TrackEntry) {
        Column(
            Modifier
                .fillMaxWidth()
                .lightClickable(enabled = track.error == null) {
                    navigateTo({ MapScreen(it, trackId = track.id) })
                }
                .padding(vertical = 0.75f.gridUnitsAsDp()),
        ) {
            LightText(
                track.name,
                LightTextVariant.Copy,
                lighten = track.error != null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LightText(
                track.error ?: Format.summary(track.distanceM, track.walkedGainM, track.hasElevation, track.walkedDurationS, track.elevationEstimated),
                LightTextVariant.Fine,
                lighten = true,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun TrailsScaffold(content: @Composable ColumnScope.() -> Unit) {
    val colors by LightThemeController.colors.collectAsState()
    LightTheme(colors = colors) {
        Column(
            Modifier.fillMaxSize().background(LightThemeTokens.colors.background),
            content = content,
        )
    }
}
