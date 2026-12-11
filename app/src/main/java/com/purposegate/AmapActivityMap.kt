package com.purposegate

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.CoordinateConverter
import com.amap.api.maps.MapView
import com.amap.api.maps.MapsInitializer
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.CircleOptions
import com.amap.api.maps.model.LatLng
import com.amap.api.services.core.LatLonPoint
import com.amap.api.services.core.ServiceSettings
import com.amap.api.services.geocoder.GeocodeResult
import com.amap.api.services.geocoder.GeocodeSearch
import com.amap.api.services.geocoder.RegeocodeQuery
import com.amap.api.services.geocoder.RegeocodeResult
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val ActivityMapPrefs = "activity_map"
internal const val AmapPrivacyUrl = "https://lbs.amap.com/pages/privacy/"

internal fun configuredAmapKey(context: Context): String =
    context.getSharedPreferences(ActivityMapPrefs, Context.MODE_PRIVATE).getString("key", null).orEmpty()

internal fun activeAmapKey(context: Context): String? {
    val preferences = context.getSharedPreferences(ActivityMapPrefs, Context.MODE_PRIVATE)
    return preferences.getString("key", null)?.takeIf { it.isNotBlank() && preferences.getBoolean("amap", false) }
}

internal fun saveActivityMap(context: Context, key: String?, useAmap: Boolean) {
    context.getSharedPreferences(ActivityMapPrefs, Context.MODE_PRIVATE).edit().apply {
        putBoolean("amap", useAmap)
        if (key != null) putString("key", key)
    }.apply()
}

@Synchronized
private fun initializeAmap(context: Context, key: String) {
    val app = context.applicationContext
    MapsInitializer.updatePrivacyShow(app, true, true)
    MapsInitializer.updatePrivacyAgree(app, true)
    ServiceSettings.updatePrivacyShow(app, true, true)
    ServiceSettings.updatePrivacyAgree(app, true)
    MapsInitializer.setApiKey(key)
    ServiceSettings.getInstance().setApiKey(key)
}

private fun ActivityCoordinates.toAmap(context: Context): LatLng =
    CoordinateConverter(context).from(CoordinateConverter.CoordType.GPS)
        .coord(LatLng(latitude, longitude)).convert() ?: LatLng(latitude, longitude)

private fun LatLng.toStoredCoordinates(context: Context): ActivityCoordinates {
    var estimate = ActivityCoordinates(latitude, longitude)
    repeat(4) {
        val projected = estimate.toAmap(context)
        estimate = ActivityCoordinates(
            estimate.latitude + latitude - projected.latitude,
            estimate.longitude + longitude - projected.longitude
        )
    }
    return estimate
}

internal suspend fun lookupActivityPlace(context: Context, point: ActivityCoordinates): SystemActivityPlace? =
    withContext(Dispatchers.Main.immediate) {
        val key = activeAmapKey(context) ?: return@withContext null
        withTimeoutOrNull(3500L) {
            suspendCancellableCoroutine { continuation ->
                try {
                    initializeAmap(context, key)
                    val search = GeocodeSearch(context.applicationContext)
                    search.setOnGeocodeSearchListener(object : GeocodeSearch.OnGeocodeSearchListener {
                        override fun onGeocodeSearched(result: GeocodeResult?, code: Int) = Unit
                        override fun onRegeocodeSearched(result: RegeocodeResult?, code: Int) {
                            if (!continuation.isActive) return
                            val address = result?.regeocodeAddress?.takeIf { code == 1000 && activeAmapKey(context) == key }
                            val full = address?.formatAddress?.takeIf { it.isNotBlank() }
                            val nearby = address?.pois.orEmpty()
                                .filter { it.distance in 0..35 && !it.title.isNullOrBlank() }
                                .minByOrNull { it.distance }?.title
                            val name = address?.building?.takeIf { it.isNotBlank() }
                                ?: nearby?.let { "$it 附近" } ?: full
                            continuation.resume(name?.let { SystemActivityPlace(shortActivityPlaceName(it, full), full) })
                        }
                    })
                    val coordinate = point.toAmap(context)
                    val query = RegeocodeQuery(LatLonPoint(coordinate.latitude, coordinate.longitude), 100f, GeocodeSearch.AMAP)
                    query.extensions = "all"
                    search.getFromLocationAsyn(query)
                } catch (_: Exception) {
                    if (continuation.isActive) continuation.resume(null)
                } catch (_: LinkageError) {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
    }

@Composable
internal fun AmapPlacePicker(
    apiKey: String,
    point: ActivityCoordinates,
    zoom: Double,
    radius: Int,
    tint: Color,
    locateRequest: ActivityCoordinates?,
    onLocated: () -> Unit,
    onCameraMoving: (Boolean) -> Unit,
    onPoint: (ActivityCoordinates, Double) -> Unit,
    onReady: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnPoint by rememberUpdatedState(onPoint)
    val currentMoving by rememberUpdatedState(onCameraMoving)
    val currentReady by rememberUpdatedState(onReady)
    val view = remember(context, apiKey) {
        runCatching {
            initializeAmap(context, apiKey)
            MapView(context).apply { onCreate(null) }
        }.getOrNull()
    }
    if (view == null) {
        LaunchedEffect(apiKey) { currentReady(false) }
        return
    }
    val map = remember(view) { view.map }
    val circle = remember(map) {
        val center = point.toAmap(context)
        map.uiSettings.isRotateGesturesEnabled = false
        map.uiSettings.isTiltGesturesEnabled = false
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(center, zoom.toFloat()))
        map.addCircle(CircleOptions().center(center).radius(radius.toDouble()).strokeWidth(2f))
    }
    DisposableEffect(view, lifecycle) {
        map.setOnMapLoadedListener { currentReady(true) }
        map.setOnCameraChangeListener(object : AMap.OnCameraChangeListener {
            override fun onCameraChange(position: CameraPosition) { currentMoving(true) }
            override fun onCameraChangeFinish(position: CameraPosition) {
                currentMoving(false)
                currentOnPoint(position.target.toStoredCoordinates(context), position.zoom.toDouble())
            }
        })
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            view.onDestroy()
        }
    }
    LaunchedEffect(circle, point, radius, tint) {
        circle.center = point.toAmap(context)
        circle.radius = radius.toDouble()
        circle.strokeColor = tint.toArgb()
        circle.fillColor = tint.copy(alpha = .24f).toArgb()
    }
    LaunchedEffect(map, locateRequest) {
        locateRequest?.let {
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(it.toAmap(context), 17f))
            onLocated()
        }
    }
    AndroidView(factory = { view }, modifier = modifier)
}
