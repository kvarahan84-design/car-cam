package com.carcam.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.hypot
import kotlinx.coroutines.delay
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline

/** The arrow showing where the car is and which way it points. */
private class CarMarker(private val density: Float) : Overlay() {
    var at: GeoPoint? = null
    var heading = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas, map: MapView, shadow: Boolean) {
        val point = at ?: return
        if (shadow) return
        val p = map.projection.toPixels(point, null)
        paint.color = Color.WHITE
        canvas.drawCircle(p.x.toFloat(), p.y.toFloat(), 13 * density, paint)
        paint.color = Color.rgb(22, 105, 214)
        canvas.save()
        canvas.rotate(heading, p.x.toFloat(), p.y.toFloat())
        val arrow = Path().apply {
            moveTo(p.x.toFloat(), p.y - 9 * density)
            lineTo(p.x + 7 * density, p.y + 8 * density)
            lineTo(p.x.toFloat(), p.y + 4 * density)
            lineTo(p.x - 7 * density, p.y + 8 * density)
            close()
        }
        canvas.drawPath(arrow, paint)
        canvas.restore()
    }
}

/** Where the route ends. */
private class Destination(private val density: Float) : Overlay() {
    var at: GeoPoint? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas, map: MapView, shadow: Boolean) {
        val point = at ?: return
        if (shadow) return
        val p = map.projection.toPixels(point, null)
        paint.color = Color.WHITE
        canvas.drawCircle(p.x.toFloat(), p.y.toFloat(), 9 * density, paint)
        paint.color = Color.rgb(255, 69, 58)
        canvas.drawCircle(p.x.toFloat(), p.y.toFloat(), 6 * density, paint)
    }
}

/** Turns the daytime map pictures into a dim night map: inverted, then greyed and tinted blue. */
private fun night(): ColorMatrixColorFilter {
    val matrix = ColorMatrix().apply { setSaturation(0.15f) }
    matrix.postConcat(
        ColorMatrix(
            floatArrayOf(
                -0.80f, 0f, 0f, 0f, 215f,
                0f, -0.80f, 0f, 0f, 222f,
                0f, 0f, -0.80f, 0f, 234f,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    )
    return ColorMatrixColorFilter(matrix)
}

/** After the map was moved by hand, how long a driving car waits before it is followed again. */
private const val RETURN_MS = 15_000L
/** Zoom levels fit for following the car; one chosen by hand within these is kept. */
private val FOLLOWING_ZOOM = 15.0..19.0
private const val USUAL_ZOOM = 17.0

/** A map that tells when a finger moves it, as opposed to merely tapping it. */
private class TouchMap(context: Context) : MapView(context) {
    var held: (Boolean) -> Unit = {}
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var x = 0f
    private var y = 0f
    private var moving = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x = event.x
                y = event.y
                // The screen around the map must not take the gesture over.
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE ->
                if (!moving && (event.pointerCount > 1 || hypot(event.x - x, event.y - y) > slop)) {
                    moving = true
                    held(true)
                }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (moving) {
                moving = false
                held(false)
            }
        }
        super.dispatchTouchEvent(event)
        return true
    }
}

/**
 * A live map that follows the car, with the route of the recording or of the guidance. It can
 * be pinched and dragged to look around; it then stays put until asked back, or until the car
 * has been driving a while.
 */
@Composable
fun MapPanel(drive: DriveState, nav: NavState, modifier: Modifier) {
    val context = LocalContext.current
    val density = context.resources.displayMetrics.density
    val marker = remember { CarMarker(density) }
    val line = remember {
        Polyline().apply {
            outlinePaint.color = Color.rgb(59, 130, 246)
            outlinePaint.strokeWidth = 6 * density
            outlinePaint.strokeCap = Paint.Cap.ROUND
        }
    }
    val flag = remember { Destination(density) }
    /** What the line was last made from. */
    val drawn = remember { arrayOfNulls<Any>(1) }
    var free by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    val map = remember {
        Configuration.getInstance().userAgentValue = context.packageName
        TouchMap(context).apply {
            setMultiTouchControls(true)
            minZoomLevel = 3.0
            maxZoomLevel = 20.0
            setTileSource(TileSourceFactory.MAPNIK)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            controller.setZoom(2.0)
            overlayManager.tilesOverlay.setColorFilter(night())
            overlayManager.tilesOverlay.loadingBackgroundColor = Color.rgb(22, 27, 34)
            overlayManager.tilesOverlay.loadingLineColor = Color.rgb(38, 46, 56)
            overlays.add(line)
            overlays.add(flag)
            overlays.add(marker)
        }
    }
    map.held = {
        held = it
        free = true
    }
    fun follow() {
        if (map.zoomLevelDouble !in FOLLOWING_ZOOM && (drive.fix != null || drive.lastKnown != null)) map.controller.setZoom(USUAL_ZOOM)
        free = false
    }
    /** North up, zoomed to show everything from start to end. */
    fun overview(route: Route) {
        free = true
        map.mapOrientation = 0f
        map.setMapCenterOffset(0, 0)
        map.zoomToBoundingBox(BoundingBox.fromGeoPoints(route.points.map { GeoPoint(it.lat, it.lon) }), false, (36 * density).toInt())
    }
    // A new destination or the end of guidance brings the car back into view.
    LaunchedEffect(nav.phase, nav.to) { follow() }
    val driving = (drive.fix?.speed ?: 0f) > 2f
    LaunchedEffect(free, held, driving) {
        if (free && !held && driving) {
            delay(RETURN_MS)
            follow()
        }
    }
    DisposableEffect(Unit) {
        map.onResume()
        onDispose {
            map.onPause()
            map.onDetach()
        }
    }
    Box(modifier.clipToBounds()) {
        AndroidView(factory = { map }, modifier = Modifier.matchParentSize(), update = { view ->
            val guided = nav.route
            val path: Any = guided ?: drive.route
            if (drawn[0] !== path) {
                drawn[0] = path
                line.setPoints(guided?.points?.map { GeoPoint(it.lat, it.lon) } ?: drive.route.map { GeoPoint(it.first, it.second) })
            }
            line.outlinePaint.strokeWidth = (if (guided != null) 9 else 6) * density
            flag.at = nav.to?.takeIf { nav.active }?.let { GeoPoint(it.lat, it.lon) }
            val heading = drive.heading ?: 0f
            // While guiding, the way ahead points up.
            val turned = nav.phase == NavPhase.DRIVING
            if (!free) {
                view.mapOrientation = if (turned) -heading else 0f
                view.setMapCenterOffset(0, if (turned) view.height / 5 else 0)
            }
            drive.fix?.let {
                val here = GeoPoint(it.lat, it.lon)
                if (marker.at == null) view.controller.setZoom(USUAL_ZOOM)
                marker.at = here
                marker.heading = heading
                if (!free) view.controller.setCenter(here)
            }
            // Until there is a reading, the place it last was, without the car drawn on it.
            if (drive.fix == null && !free) drive.lastKnown?.let {
                if (view.zoomLevelDouble < FOLLOWING_ZOOM.start) view.controller.setZoom(USUAL_ZOOM)
                view.controller.setCenter(GeoPoint(it.first, it.second))
            }
            view.invalidate()
        })
        if (drive.fix == null) {
            if (drive.lastKnown == null) Label("Waiting for GPS…", Modifier.align(Alignment.Center))
            else Label("Last known spot · waiting for GPS…", Modifier.align(Alignment.TopStart))
        }
        Label("© OpenStreetMap", Modifier.align(Alignment.BottomEnd))
        val route = nav.route
        if (free) MapButton("Re-centre", Modifier.align(Alignment.TopEnd)) { follow() }
        else if (route != null && nav.phase == NavPhase.DRIVING) MapButton("Whole route", Modifier.align(Alignment.TopEnd)) { overview(route) }
    }
}

/** The road one video covers, with its marked moments. Starts out showing all of it. */
@Composable
fun TripMap(points: List<TrackPoint>, marks: List<Long>, modifier: Modifier) {
    val context = LocalContext.current
    val density = context.resources.displayMetrics.density
    val map = remember(points) {
        Configuration.getInstance().userAgentValue = context.packageName
        TouchMap(context).apply {
            setMultiTouchControls(true)
            minZoomLevel = 3.0
            maxZoomLevel = 20.0
            setTileSource(TileSourceFactory.MAPNIK)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            overlayManager.tilesOverlay.setColorFilter(night())
            overlayManager.tilesOverlay.loadingBackgroundColor = Color.rgb(22, 27, 34)
            val road = points.map { GeoPoint(it.lat, it.lon) }
            overlays.add(Polyline().apply {
                outlinePaint.color = Color.rgb(59, 130, 246)
                outlinePaint.strokeWidth = 6 * density
                outlinePaint.strokeCap = Paint.Cap.ROUND
                setPoints(road)
            })
            marks.forEach { ms ->
                val near = points.minByOrNull { kotlin.math.abs(it.ms - ms) } ?: return@forEach
                overlays.add(Destination(density).apply { at = GeoPoint(near.lat, near.lon) })
            }
            addOnFirstLayoutListener { _, _, _, _, _ ->
                val box = BoundingBox.fromGeoPoints(road)
                // A video taken standing still has no extent to zoom to.
                if (box.latitudeSpan < 0.001 && box.longitudeSpanWithDateLine < 0.001) controller.setZoom(USUAL_ZOOM)
                else zoomToBoundingBox(box, false, (36 * density).toInt())
                controller.setCenter(box.centerWithDateLine)
            }
        }
    }
    DisposableEffect(map) {
        map.onResume()
        onDispose {
            map.onPause()
            map.onDetach()
        }
    }
    Box(modifier.clipToBounds()) {
        AndroidView(factory = { map }, modifier = Modifier.matchParentSize())
        Label("© OpenStreetMap", Modifier.align(Alignment.BottomEnd))
    }
}

@Composable
private fun MapButton(text: String, modifier: Modifier, click: () -> Unit) {
    Text(
        text, color = ComposeColor.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(8.dp).clip(RoundedCornerShape(18.dp)).background(ComposeColor(0xDD000000))
            .clickable(onClick = click).padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

@Composable
private fun Label(text: String, modifier: Modifier) {
    Text(
        text, color = ComposeColor.White, fontSize = 10.sp,
        modifier = modifier.padding(8.dp).background(ComposeColor(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
    )
}
