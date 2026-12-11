package com.gauthierhien.trails

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import kotlinx.coroutines.launch

/** Asks before deleting every downloaded map. Tracks stay. */
class ClearMapsScreen(sealedActivity: SealedLightActivity) : SimpleLightScreen<Unit>(sealedActivity) {
    @Composable
    override fun Content() {
        val scope = rememberCoroutineScope()
        val download by MapDownloads.state.collectAsState()
        val busy = download is MapDownloads.State.Running
        var clearing by remember { mutableStateOf(false) }
        TrailsScaffold {
            Box(Modifier.fillMaxWidth().weight(1f).padding(2f.gridUnitsAsDp())) {
                LightText(
                    when {
                        busy -> "A map is downloading.\nStop it before clearing maps."
                        clearing -> "Clearing maps…"
                        else -> "Delete every downloaded map?\nTracks stay. Maps can be downloaded again."
                    },
                    LightTextVariant.Copy,
                    align = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            LightBottomBar(
                buildList {
                    add(LightBarButton.Text("CANCEL", onClick = { goBack() }))
                    if (!busy && !clearing) add(LightBarButton.Text("CLEAR", onClick = {
                        clearing = true
                        scope.launch {
                            MapDownloads.clearAll(lightContext.filesDir)
                            goBack()
                        }
                    }))
                },
            )
        }
    }
}
