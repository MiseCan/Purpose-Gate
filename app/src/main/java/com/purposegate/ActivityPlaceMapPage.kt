@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.purposegate

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import kotlinx.coroutines.launch
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.*

private const val RangeSource = "activity-place-range"
private const val OsmStyle = """
{
  "version": 8,
  "sources": {
    "osm": {
      "type": "raster",
      "tiles": ["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
      "tileSize": 256,
      "maxzoom": 19,
      "attribution": "© OpenStreetMap contributors"
    }
  },
  "layers": [{"id": "osm", "type": "raster", "source": "osm"}]
}
"""

private object ActivityMapNetwork {
    private var initialized = false

    fun initialize(context: Context) {
        if (initialized) return
        MapLibre.getInstance(context.applicationContext)
        HttpRequestUtil.setOkHttpClient(
            OkHttpClient.Builder()
                .cache(Cache(File(context.cacheDir, "activity-map-tiles"), 32L * 1024 * 1024))
                .addInterceptor { chain ->
                    val request = chain.request().newBuilder()
                        .header("User-Agent", "PurposeGate/${BuildConfig.VERSION_NAME} (https://github.com/MiseCan/PurposeGate)")
                        .build()
                    chain.proceed(request)
                }
                .build()
        )
        initialized = true
    }
}

@Composable
internal fun ActivityPlaceMapPage(
    existing: ActivityPlace?,
    nearby: ActivityCoordinates?,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val amapKey = remember(context) { activeAmapKey(context) }
    var amapReady by remember { mutableStateOf(false) }
    var amapLocateRequest by remember { mutableStateOf<ActivityCoordinates?>(null) }
    val initial = existing?.location ?: nearby ?: ActivityCoordinates(32.06, 118.79)
    var latitude by rememberSaveable { mutableDoubleStateOf(initial.latitude) }
    var longitude by rememberSaveable { mutableDoubleStateOf(initial.longitude) }
    var zoom by rememberSaveable { mutableDoubleStateOf(if (existing != null || nearby != null) 16.0 else 14.0) }
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var radius by rememberSaveable { mutableIntStateOf(existing?.radiusMeters ?: 120) }
    val radiusSlider = remember { SliderState(value = radius.toFloat(), trackRange = 25f..1000f) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var overlay by remember { mutableStateOf<GeoJsonSource?>(null) }
    var cameraMoving by remember { mutableStateOf(false) }
    var mapFailed by remember { mutableStateOf(false) }
    var locating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    val latestRangeColor by rememberUpdatedState(colors.primary.toArgb())
    val point = ActivityCoordinates(latitude, longitude)

    fun locate() {
        if (locating) return
        locating = true
        message = null
        scope.launch {
            val location = currentActivityLocation(context)
            if (location == null) {
                message = "暂时无法定位，可以拖动地图手动选点。"
            } else {
                if (amapKey != null) amapLocateRequest = location
                else map?.animateCamera(
                    CameraUpdateFactory.newLatLngZoom(LatLng(location.latitude, location.longitude), 17.0)
                )
            }
            locating = false
        }
    }

    val mapView = remember(context, amapKey) {
        if (amapKey != null) return@remember null
        ActivityMapNetwork.initialize(context)
        MapView(
            context,
            MapLibreMapOptions.createFromAttributes(context, null)
                .textureMode(true)
                .tiltGesturesEnabled(false)
                .rotateGesturesEnabled(false)
                .logoEnabled(false)
                .attributionEnabled(false)
        ).apply {
            onCreate(null)
            addOnDidFailLoadingMapListener { mapFailed = true }
            getMapAsync { readyMap ->
                readyMap.moveCamera(
                    CameraUpdateFactory.newLatLngZoom(LatLng(latitude, longitude), zoom)
                )
                readyMap.addOnCameraMoveStartedListener { cameraMoving = true }
                readyMap.addOnCameraIdleListener {
                    cameraMoving = false
                    val position = readyMap.cameraPosition
                    position.target?.let { target ->
                        latitude = target.latitude
                        longitude = ((target.longitude + 540.0) % 360.0) - 180.0
                    }
                    zoom = position.zoom
                }
                readyMap.setStyle(Style.Builder().fromJson(OsmStyle)) { style ->
                    val source = GeoJsonSource(RangeSource)
                    style.addSource(source)
                    style.addLayer(FillLayer("range-fill", RangeSource).withProperties(
                        fillColor(latestRangeColor), fillOpacity(0.24f)
                    ))
                    style.addLayer(LineLayer("range-outline", RangeSource).withProperties(
                        lineColor(latestRangeColor), lineWidth(2f)
                    ))
                    overlay = source
                    mapFailed = false
                }
                map = readyMap
            }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        if (mapView == null) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }
    LaunchedEffect(overlay, point, radius) {
        overlay?.setGeoJson(placeRange(point, radius))
    }

    val listState = rememberLazyListState()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        topBar = {
            PurposeTopBar(
                if (existing == null) "添加常用地点" else "编辑常用地点",
                scroll,
                listState,
                onBack
            )
        }
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            val mapHeight = (maxHeight * 0.48f).coerceAtMost(360.dp)
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(mapHeight)) {
                    if (amapKey != null) {
                        AmapPlacePicker(amapKey, point, zoom, radius, colors.primary,
                            locateRequest = amapLocateRequest, onLocated = { amapLocateRequest = null },
                            onCameraMoving = { cameraMoving = it },
                            onPoint = { selected, level ->
                                latitude = selected.latitude
                                longitude = selected.longitude
                                zoom = level
                            },
                            onReady = { amapReady = it; mapFailed = !it },
                            modifier = Modifier.fillMaxSize())
                    } else if (mapView != null) {
                        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
                    }
                    if (overlay != null || amapReady) {
                        Surface(
                            modifier = Modifier.align(Alignment.Center).size(12.dp),
                            shape = androidx.compose.foundation.shape.CircleShape,
                            color = colors.primary,
                            border = androidx.compose.foundation.BorderStroke(2.dp, colors.surface)
                        ) {}
                    }
                    if (amapKey == null) Surface(
                        modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
                        shape = MaterialTheme.shapes.small
                    ) {
                        TextButton(onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW,
                                Uri.parse("https://www.openstreetmap.org/copyright")))
                        }) { Text("© OpenStreetMap 贡献者") }
                    }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f).nestedScroll(scroll.nestedScrollConnection),
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (mapFailed) "地图加载失败，请检查网络。" else "拖动地图，将中心点移到要标记的位置。",
                                style = MaterialTheme.typography.bodySmall)
                            FilledTonalButton(onClick = {
                                if (hasActivityLocationPermission(context)) locate()
                                else message = "请在「权限与配置」开启位置权限，也可以手动选点。"
                            }, enabled = (map != null || amapReady) && !locating) {
                                Text(if (locating) "正在定位…" else "定位到当前位置")
                            }
                            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            OutlinedTextField(
                                value = name, onValueChange = { name = it.take(40) },
                                label = { Text("地点名称") }, placeholder = { Text("例如宿舍") },
                                singleLine = true, modifier = Modifier.fillMaxWidth()
                            )
                            Text("识别半径 ${radius} 米")
                            Slider(
                                state = radiusSlider,
                                onValueChange = {
                                    radiusSlider.value = it
                                    radius = it.roundToInt()
                                }
                            )
                            Button(
                                onClick = {
                                    val place = ActivityPlace(existing?.id ?: System.currentTimeMillis(), name.trim(), point, radius)
                                    PurposeGateStore.updateActivityPlaces(context) { places ->
                                        if (existing == null) places + place
                                        else places.map { if (it.id == existing.id) place else it }
                                    }
                                    onBack()
                                },
                                enabled = name.isNotBlank() && (overlay != null || amapReady) && !cameraMoving,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("保存地点") }
                        }
                    }
                }
            }
        }
    }
}

private fun placeRange(center: ActivityCoordinates, radius: Int): Polygon {
    val latitude = Math.toRadians(center.latitude)
    val longitude = Math.toRadians(center.longitude)
    val angularDistance = radius / 6371008.8
    val ring = (0 until 64).map { index ->
        val bearing = 2 * PI * index / 64
        val targetLatitude = asin(sin(latitude) * cos(angularDistance) +
            cos(latitude) * sin(angularDistance) * cos(bearing))
        val targetLongitude = longitude + atan2(
            sin(bearing) * sin(angularDistance) * cos(latitude),
            cos(angularDistance) - sin(latitude) * sin(targetLatitude)
        )
        Point.fromLngLat(Math.toDegrees(targetLongitude), Math.toDegrees(targetLatitude))
    }
    return Polygon.fromLngLats(listOf(ring + ring.first()))
}
