package com.gauthierhien.trails

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.gauthierhien.trails.render.MapTiles
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keep screen on, stored maps, and About. */
class SettingsScreen(sealedActivity: SealedLightActivity) : SimpleLightScreen<Unit>(sealedActivity) {
    private val settings by lazy { TrailsSettings(lightContext.filesDir) }
    private val shown = mutableIntStateOf(0)

    override fun willShow() { shown.intValue++ }

    @Composable
    override fun Content() {
        var keepOn by remember { mutableStateOf(settings.keepScreenOn) }
        var mapBytes by remember { mutableStateOf<Long?>(null) }
        LaunchedEffect(shown.intValue) {
            mapBytes = withContext(Dispatchers.IO) { MapTiles.storedBytes(lightContext.filesDir) }
        }
        TrailsScaffold {
            LightTopBar(
                leftButton = LightBarButton.LightIcon(LightIcons.BACK, onClick = { goBack() }),
                center = LightTopBarCenter.Text("Settings"),
                modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp()),
            )
            LightScrollView(Modifier.weight(1f).padding(horizontal = 1f.gridUnitsAsDp())) {
                Row(
                    Modifier.fillMaxWidth()
                        .lightClickable { keepOn = !keepOn; settings.keepScreenOn = keepOn }
                        .padding(vertical = 0.75f.gridUnitsAsDp()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        LightText("Keep screen on", LightTextVariant.Copy)
                        LightText("In Follow. Uses more battery.", LightTextVariant.Fine, lighten = true)
                    }
                    LightIcon(if (keepOn) LightIcons.TOGGLE_STATE_ON else LightIcons.TOGGLE_STATE_OFF)
                }
                val bytes = mapBytes
                Column(
                    Modifier.fillMaxWidth()
                        .lightClickable(enabled = bytes != null && bytes > 0) { navigateTo({ ClearMapsScreen(it) }) }
                        .padding(vertical = 0.75f.gridUnitsAsDp()),
                ) {
                    LightText("Maps", LightTextVariant.Copy)
                    LightText(
                        when {
                            bytes == null -> "…"
                            bytes == 0L -> "No maps downloaded"
                            else -> "${Format.megabytes(bytes)} on this phone · tap to clear"
                        },
                        LightTextVariant.Fine,
                        lighten = true,
                    )
                }
                Column(
                    Modifier.fillMaxWidth()
                        .lightClickable { navigateTo({ AboutScreen(it) }) }
                        .padding(vertical = 0.75f.gridUnitsAsDp()),
                ) {
                    LightText("About", LightTextVariant.Copy)
                    LightText("Map sources, and what leaves the phone", LightTextVariant.Fine, lighten = true)
                }
            }
        }
    }
}
