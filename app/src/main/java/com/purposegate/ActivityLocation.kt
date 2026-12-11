package com.purposegate

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

internal data class ActivityCoordinates(val latitude: Double, val longitude: Double) {
    fun display(): String = String.format(Locale.ROOT, "%.4f, %.4f", latitude, longitude)
}

internal data class ActivityPlace(
    val id: Long, val name: String, val location: ActivityCoordinates, val radiusMeters: Int = 120,
)

internal val ActivityLocationPermissions = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
)

internal fun hasActivityLocationPermission(context: Context): Boolean =
    ActivityLocationPermissions.any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

internal fun hasBackgroundActivityLocationPermission(context: Context): Boolean =
    hasActivityLocationPermission(context) &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
internal suspend fun currentActivityLocation(context: Context): ActivityCoordinates? {
    if (!hasActivityLocationPermission(context)) return null
    val manager = context.getSystemService(LocationManager::class.java)
    val providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
        .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
    val now = android.os.SystemClock.elapsedRealtimeNanos()
    val fresh = providers.mapNotNull { provider ->
        runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
    }.filter { location ->
        now - location.elapsedRealtimeNanos in 0L..30_000_000_000L &&
            location.hasAccuracy() && location.accuracy <= 35f
    }.minByOrNull { it.accuracy }
    if (fresh != null) return ActivityCoordinates(fresh.latitude, fresh.longitude)
    for (provider in providers) {
        val location = withTimeoutOrNull(4000L) {
            suspendCancellableCoroutine { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                try {
                    manager.getCurrentLocation(provider, signal, context.mainExecutor) {
                        if (continuation.isActive) continuation.resume(it)
                    }
                } catch (_: SecurityException) {
                    if (continuation.isActive) continuation.resume(null)
                } catch (_: IllegalArgumentException) {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
        if (location != null) return ActivityCoordinates(location.latitude, location.longitude)
    }
    return null
}

internal fun matchActivityPlace(point: ActivityCoordinates, places: List<ActivityPlace>): String? =
    places.map { place ->
        val result = FloatArray(1)
        Location.distanceBetween(point.latitude, point.longitude,
            place.location.latitude, place.location.longitude, result)
        place to result[0]
    }.filter { (place, distance) -> distance <= place.radiusMeters }
        .minByOrNull { it.second }?.first?.name

internal data class SystemActivityPlace(val shortName: String, val fullAddress: String?)

private val AddressParts = Regex("""[，,；;]|[0-9]+\s*号(?=\s*\S)""")

private val CampusPrefix = Regex("""南京工程学院\s*[（(]?\s*江宁校区\s*[）)]?""")

internal fun shortActivityPlaceName(name: String, fullAddress: String? = null): String {
    val building = sequenceOf(name, fullAddress).filterNotNull().mapNotNull { text ->
        val campus = CampusPrefix.find(text) ?: return@mapNotNull null
        text.substring(campus.range.last + 1)
            .trimStart { it.isWhitespace() || it in "-—·、，,：:／/（）()" }
            .trim()
            .takeIf { it.any(Char::isLetter) && it !in setOf("附近", "校内", "校园内") }
    }.firstOrNull()
    if (building != null) return building
    return name.split(AddressParts).lastOrNull()?.trim()?.takeIf { it.length >= 2 } ?: name
}
