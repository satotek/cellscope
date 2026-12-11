package dev.satotek.cellscope.data.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.SystemClock

data class LocationReading(
    val coordinates: Pair<Double, Double>,
    val accuracyM: Float?,
    val altitudeM: Double? = null,
    val speedMps: Float? = null,
    val bearing: Float? = null,
    val hasBearing: Boolean = false,
    /** When the fix was taken, on the elapsed-realtime clock; batched fixes arrive well after it. */
    val atElapsedMs: Long? = null,
)

/** The GPS feed the sampling engine starts and stops; lets tests supply fixes directly. */
interface LocationSource {
    /**
     * Starts or restarts the feed. A [maxDelayMs] above zero lets the platform hold fixes and hand
     * them over together, so the app is woken once per batch instead of once per fix. [lowPower]
     * asks for a coarse position without GNSS, for places where satellites give nothing usable.
     */
    fun start(maxDelayMs: Long = 0L, lowPower: Boolean = false, onLocation: (LocationReading) -> Unit)
    fun stop()
}

class LocationRepository(context: Context) : LocationSource {
    private val app = context.applicationContext
    private val manager = app.getSystemService(LocationManager::class.java)
    private var listener: LocationListener? = null

    override fun start(maxDelayMs: Long, lowPower: Boolean, onLocation: (LocationReading) -> Unit) {
        stop()
        if (app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        fun deliver(location: Location) = onLocation(
            LocationReading(
                location.latitude to location.longitude,
                if (location.hasAccuracy()) location.accuracy else null,
                if (location.hasAltitude()) location.altitude else null,
                if (location.hasSpeed()) location.speed else null,
                if (location.hasBearing()) location.bearing else null,
                location.hasBearing(),
                location.elapsedRealtimeNanos / 1_000_000L,
            ),
        )
        val next = LocationListener { deliver(it) }
        listener = next
        // The fused provider gives the GPS fix outdoors and a Wi-Fi or cell one where satellites are
        // out of sight; GPS alone left the map without a position indoors for hours. Phones without
        // it fall back to GPS. Every reading carries its accuracy, so vague ones can be told apart.
        val provider = if (manager.hasProvider(LocationManager.FUSED_PROVIDER)) LocationManager.FUSED_PROVIDER else LocationManager.GPS_PROVIDER
        try {
            val request = LocationRequest.Builder(if (lowPower) LOW_POWER_UPDATE_MS else UPDATE_MS)
                .setQuality(if (lowPower) LocationRequest.QUALITY_BALANCED_POWER_ACCURACY else LocationRequest.QUALITY_HIGH_ACCURACY)
                .setMaxUpdateDelayMillis(maxDelayMs)
                .build()
            manager.requestLocationUpdates(provider, request, app.mainExecutor, next)
            // A last fix can be hours old; only a recent one stands in until the first update.
            manager.getLastKnownLocation(provider)
                ?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos <= LAST_FIX_MAX_AGE_NS }
                ?.let { deliver(it) }
        } catch (_: SecurityException) {
            stop()
        } catch (_: IllegalArgumentException) {
            // GPS is optional on devices that otherwise provide telephony data.
            stop()
        }
    }

    override fun stop() {
        listener?.let { current -> val _ = runCatching { manager.removeUpdates(current) } }
        listener = null
    }

    private companion object {
        const val UPDATE_MS = 2_000L

        // A coarse fix only keeps samples roughly placed; Wi-Fi scans are throttled below this anyway.
        const val LOW_POWER_UPDATE_MS = 10_000L
        const val LAST_FIX_MAX_AGE_NS = 60_000_000_000L
    }
}
