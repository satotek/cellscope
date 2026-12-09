package dev.satotek.cellscope.data.location

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import dev.satotek.cellscope.data.map.MapPalette
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * The town the device is in, for the map header. The platform geocoder may send coordinates to a
 * network service, so it is asked only while the map is on screen and only after a real move,
 * not on every GPS fix.
 */
class PlaceNameResolver(context: Context) {
    private val app = context.applicationContext
    private val _name = MutableStateFlow<String?>(null)
    val name: StateFlow<String?> = _name

    // Written from the geocoder's callback thread.
    @Volatile private var resolvedAt: Pair<Double, Double>? = null

    @Volatile private var resolvedLanguage: String? = null

    @Volatile private var inFlight = false

    fun update(lat: Double, lon: Double) {
        if (inFlight || !Geocoder.isPresent()) return
        val language = MapPalette.appLanguage(app)
        val last = resolvedAt
        if (last != null && language == resolvedLanguage && distanceM(last, lat to lon) < MIN_MOVE_M) return
        inFlight = true
        runCatching {
            Geocoder(app, Locale.forLanguageTag(language)).getFromLocation(
                lat,
                lon,
                1,
                object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) {
                        addresses.firstOrNull()?.let { _name.value = label(it) }
                        resolvedAt = lat to lon
                        resolvedLanguage = language
                        inFlight = false
                    }

                    override fun onError(errorMessage: String?) {
                        // Keep the previous name: a failed lookup while moving is better shown stale than blank.
                        inFlight = false
                    }
                },
            )
        }.onFailure { inFlight = false }
    }

    private fun label(a: Address): String? {
        // City first, then the ward or district: "北九州市 小倉北区". Rural results may only carry the prefecture.
        val city = a.locality ?: a.subAdminArea ?: a.adminArea
        return listOfNotNull(city, a.subLocality?.takeIf { it != city }).joinToString(" ").ifEmpty { null }
    }

    private fun distanceM(a: Pair<Double, Double>, b: Pair<Double, Double>): Float {
        val out = FloatArray(1)
        Location.distanceBetween(a.first, a.second, b.first, b.second, out)
        return out[0]
    }

    private companion object {
        const val MIN_MOVE_M = 250f
    }
}
