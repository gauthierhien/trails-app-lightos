package com.gauthierhien.trails.follow

import com.thelightphone.sdk.callRemoteServiceMethod
import com.thelightphone.sdk.shared.LightServiceMethod
import com.thelightphone.sdk.shared.getOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Fix(val lat: Double, val lon: Double, val accuracyM: Double?, val timeMs: Long) {
    /** Too old or too rough to move the progress: shown as a hollow marker. */
    fun isUsable(nowMs: Long) =
        nowMs - timeMs <= MAX_AGE_MS && accuracyM != null && accuracyM >= 0 && accuracyM <= MAX_ACCURACY_M

    companion object {
        const val MAX_AGE_MS = 15_000L
        const val MAX_ACCURACY_M = 50.0
    }
}

/**
 * Location while Follow is on screen. LightOS keeps the GPS on while any tool holds a lease from
 * the last minute; the lease is renewed every 20 s and released as soon as we stop, so the GPS
 * only runs while the screen is on and Follow is showing. LightOS updates every ~2 s.
 */
class LocationFeed(private val scope: CoroutineScope) {
    private var job: Job? = null
    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix

    /** Safe to call again while running. */
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            val lease = launch {
                while (isActive) {
                    callRemoteServiceMethod(LightServiceMethod.RequestLocationUpdates, Unit)
                    delay(LEASE_MS)
                }
            }
            try {
                while (isActive) {
                    val r = callRemoteServiceMethod(LightServiceMethod.GetCurrentLocation, Unit).getOrNull()
                    val lat = r?.latitude
                    val lon = r?.longitude
                    val ts = r?.timestampMs
                    if (lat != null && lon != null && ts != null && ts != _fix.value?.timeMs) {
                        _fix.value = Fix(lat, lon, r.accuracyMeters, ts)
                    }
                    delay(POLL_MS)
                }
            } finally {
                lease.cancel()
                withContext(NonCancellable) {
                    callRemoteServiceMethod(LightServiceMethod.ReleaseLocationUpdates, Unit)
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    companion object {
        const val LEASE_MS = 20_000L
        const val POLL_MS = 2_000L
    }
}
