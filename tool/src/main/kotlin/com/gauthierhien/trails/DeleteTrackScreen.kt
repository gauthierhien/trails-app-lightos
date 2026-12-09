package com.gauthierhien.trails

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.gauthierhien.trails.store.TrackStore
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import kotlinx.coroutines.launch

/** Asks before deleting a track: the .gpx file goes too, also from the Tool Manager. */
class DeleteTrackScreen(
    sealedActivity: SealedLightActivity,
    private val trackId: String,
    private val name: String,
) : SimpleLightScreen<Unit>(sealedActivity) {

    @Composable
    override fun Content() {
        val scope = rememberCoroutineScope()
        val store = TrackStore.get(lightContext.fileShare, lightContext.filesDir)
        TrailsScaffold {
            Box(Modifier.fillMaxWidth().weight(1f).padding(2f.gridUnitsAsDp())) {
                LightText(
                    "Delete $name?\nThe .gpx file is removed from the phone.",
                    LightTextVariant.Copy,
                    align = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            LightBottomBar(
                listOf(
                    LightBarButton.Text("Cancel", onClick = { goBack() }),
                    LightBarButton.Text("Delete", onClick = {
                        scope.launch {
                            store.delete(trackId)
                            goBack()
                        }
                    }),
                ),
            )
        }
    }
}
