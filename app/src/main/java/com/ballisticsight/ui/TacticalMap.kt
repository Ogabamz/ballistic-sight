package com.ballisticsight.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.ballisticsight.core.geo.GeoPoint
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val SRC_LINE = "bs-line"
private const val SRC_LAUNCHER = "bs-launcher"
private const val SRC_TARGET = "bs-target"

/** Map types the user can pick. */
object MapTypes {
    const val MAP = "map"
    const val SATELLITE = "satellite"
    const val OFFLINE = "offline"
}

private fun styleJson(mapType: String, offlineMbtilesPath: String?): String {
    val source = when {
        mapType == MapTypes.OFFLINE && offlineMbtilesPath != null ->
            """{"type":"raster","url":"mbtiles://$offlineMbtilesPath","tileSize":256}"""
        mapType == MapTypes.SATELLITE ->
            """{"type":"raster","tiles":["https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"],"tileSize":256,"maxzoom":19,"attribution":"Imagery © Esri, Maxar, Earthstar Geographics"}"""
        else ->
            """{"type":"raster","tiles":["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],"tileSize":256,"maxzoom":19,"attribution":"© OpenStreetMap contributors"}"""
    }
    return """
        {"version":8,
         "sources":{"base":$source},
         "layers":[
           {"id":"bg","type":"background","paint":{"background-color":"#0B1120"}},
           {"id":"base","type":"raster","source":"base"}
         ]}
    """.trimIndent()
}

private fun addOverlayLayers(style: Style) {
    style.addSource(GeoJsonSource(SRC_LINE))
    style.addSource(GeoJsonSource(SRC_LAUNCHER))
    style.addSource(GeoJsonSource(SRC_TARGET))
    style.addLayer(
        LineLayer("bs-line-layer", SRC_LINE).withProperties(
            PropertyFactory.lineColor("#38BDF8"),
            PropertyFactory.lineWidth(3f),
            PropertyFactory.lineDasharray(arrayOf(2f, 1.5f))
        )
    )
    style.addLayer(
        CircleLayer("bs-launcher-layer", SRC_LAUNCHER).withProperties(
            PropertyFactory.circleColor("#22C55E"),
            PropertyFactory.circleRadius(8f),
            PropertyFactory.circleStrokeColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(2f)
        )
    )
    style.addLayer(
        CircleLayer("bs-target-layer", SRC_TARGET).withProperties(
            PropertyFactory.circleColor("#EF4444"),
            PropertyFactory.circleRadius(9f),
            PropertyFactory.circleStrokeColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(2.5f)
        )
    )
}

private fun updateOverlays(style: Style, launcher: GeoPoint, target: GeoPoint, hasTarget: Boolean) {
    val lp = Point.fromLngLat(launcher.lonDeg, launcher.latDeg)
    val tp = Point.fromLngLat(target.lonDeg, target.latDeg)
    style.getSourceAs<GeoJsonSource>(SRC_LAUNCHER)?.setGeoJson(Feature.fromGeometry(lp))
    if (hasTarget) {
        style.getSourceAs<GeoJsonSource>(SRC_TARGET)?.setGeoJson(Feature.fromGeometry(tp))
        style.getSourceAs<GeoJsonSource>(SRC_LINE)?.setGeoJson(
            Feature.fromGeometry(LineString.fromLngLats(listOf(lp, tp)))
        )
    } else {
        style.getSourceAs<GeoJsonSource>(SRC_TARGET)?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        style.getSourceAs<GeoJsonSource>(SRC_LINE)?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
    }
}

/**
 * A real slippy map (street, satellite or offline MBTiles).
 * Pinch to zoom, drag to pan, tap to place the target.
 */
@Composable
fun TacticalMap(
    modifier: Modifier,
    launcher: GeoPoint,
    target: GeoPoint,
    hasTarget: Boolean,
    hasGpsFix: Boolean,
    mapType: String,
    offlineMbtilesPath: String?,
    recenterSignal: Int,
    onTap: (Double, Double) -> Unit
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnTap by rememberUpdatedState(onTap)

    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }

    DisposableEffect(lifecycle, mapView) {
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
            try {
                mapView.onPause()
                mapView.onStop()
                mapView.onDestroy()
            } catch (_: Exception) {
            }
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            m.cameraPosition = CameraPosition.Builder()
                .target(LatLng(launcher.latDeg, launcher.lonDeg))
                .zoom(15.0)
                .build()
            m.addOnMapClickListener { ll ->
                currentOnTap(ll.latitude, ll.longitude)
                true
            }
            map = m
        }
    }

    // Load or switch the base map.
    LaunchedEffect(map, mapType, offlineMbtilesPath) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(Style.Builder().fromJson(styleJson(mapType, offlineMbtilesPath))) { s ->
            addOverlayLayers(s)
            style = s
        }
    }

    // Draw the launcher, target and line.
    LaunchedEffect(style, launcher, target, hasTarget) {
        val s = style ?: return@LaunchedEffect
        updateOverlays(s, launcher, target, hasTarget)
    }

    // Move the camera to the launcher when GPS first fixes, or when asked.
    LaunchedEffect(map, hasGpsFix, recenterSignal) {
        val m = map ?: return@LaunchedEffect
        m.animateCamera(CameraUpdateFactory.newLatLng(LatLng(launcher.latDeg, launcher.lonDeg)))
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}
