package com.gauthierhien.trails.spikes

import android.view.KeyEvent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import com.thelightphone.sdk.checkPermission
import com.thelightphone.sdk.rememberPermissionRequestLauncher
import com.thelightphone.sdk.shared.LightServiceMethod
import com.thelightphone.sdk.shared.asKotlinResult
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import com.gauthierhien.trails.TrailsScaffold
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable

/** GAU-558 test bench. Temporary: spikes branch only. */
class SpikesScreen(sealedActivity: SealedLightActivity) : SimpleLightScreen<Unit>(sealedActivity) {
    private var keepOn by mutableStateOf(false)

    init { Spikes.attach(lightContext.fileShare) }

    override fun willShow() = Spikes.log("willShow")
    override fun willHide() = Spikes.log("willHide")
    override fun onAppPause() = Spikes.log("onAppPause")

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        Spikes.log("key DOWN ${KeyEvent.keyCodeToString(keyCode)} ($keyCode) repeat=${event.repeatCount}")
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        Spikes.log("key UP ${KeyEvent.keyCodeToString(keyCode)} ($keyCode)")
        return true
    }

    @Composable
    override fun Content() {
        val tail by Spikes.tail.collectAsState()
        val gpsOn by Spikes.gpsOn.collectAsState()
        val netOn by Spikes.netOn.collectAsState()
        val scope = rememberCoroutineScope()
        val permLauncher = rememberPermissionRequestLauncher(android.Manifest.permission.ACCESS_FINE_LOCATION)
        TrailsScaffold {
            LightTopBar(
                leftButton = LightBarButton.LightIcon(LightIcons.BACK, onClick = { goBack() }),
                center = LightTopBarCenter.Text("Spikes"),
                modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp()),
            )
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp())
                    .then(if (keepOn) Modifier.keepScreenOn() else Modifier),
            ) {
                Action("Keep screen on: ${if (keepOn) "ON" else "OFF"}") {
                    keepOn = !keepOn; Spikes.log("keepScreenOn=$keepOn")
                }
                Action("GPS log: ${if (gpsOn) "ON" else "OFF"}") {
                    scope.launch {
                        val granted = checkPermission(android.Manifest.permission.ACCESS_FINE_LOCATION).asKotlinResult
                            .map { it.permissionResult == LightServiceMethod.GetPermission.Result.Granted }
                            .getOrDefault(false)
                        Spikes.log("location permission granted=$granted")
                        if (granted || gpsOn) Spikes.toggleGps() else permLauncher?.launch()
                    }
                }
                Action("Test HTTPS") { Spikes.testHttps() }
                Action("Net loop (app): ${if (netOn) "ON" else "OFF"}") { Spikes.toggleNetLoop() }
                Action("Net loop (job, 5 min)") { Spikes.startJob(lightContext) }
            }
            LightScrollView(Modifier.weight(1f).padding(horizontal = 1f.gridUnitsAsDp())) {
                tail.forEach { LightText(it, LightTextVariant.Superfine, lighten = true) }
            }
        }
    }

    @Composable
    private fun Action(label: String, onClick: () -> Unit) {
        LightText(
            label,
            LightTextVariant.Copy,
            modifier = Modifier.fillMaxWidth().lightClickable(onClick = onClick)
                .padding(vertical = 0.3f.gridUnitsAsDp()),
        )
    }
}
