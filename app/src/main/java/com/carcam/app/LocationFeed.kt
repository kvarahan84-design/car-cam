package com.carcam.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Satellite readings once a second, rougher Wi-Fi and cell positions while those are missing,
 * and now and then the name of the street.
 */
class LocationFeed(
    private val context: Context,
    private val onFix: (Fix) -> Unit,
    private val onPlace: (String) -> Unit,
    /** Satellites used for the position, satellites listed, and how well they come in. */
    private val onSatellites: (Int, Int, GpsSignal) -> Unit,
) : LocationListener {
    private val manager = context.getSystemService(LocationManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var running = false
    private var namedLat = 0.0
    private var namedLon = 0.0
    private var namedAt = 0L
    private var chooser = FixChooser()
    private var loggedAt = 0L
    private var wasLocked = false

    private val satellites = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            val all = 0 until status.satelliteCount
            val used = all.count { status.usedInFix(it) }
            val figures = all.map { status.getCn0DbHz(it) }
            val strength = GpsSignal.strength(figures)
            onSatellites(used, status.satelliteCount, GpsSignal.of(strength))
            // Without a lock this is written down, to be compared with when the cam was plugged in.
            val now = SystemClock.elapsedRealtime()
            val locked = used >= 4
            if (locked != wasLocked || !locked && now - loggedAt >= 30_000) {
                wasLocked = locked
                loggedAt = now
                Journal.note(context, "satellites used $used of ${status.satelliteCount}, strength %.0f dB-Hz".format(Locale.US, strength))
            }
        }
    }

    fun start() {
        if (running) return
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        chooser = FixChooser()
        val rough = if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER else LocationManager.NETWORK_PROVIDER
        for (provider in listOf(LocationManager.GPS_PROVIDER, rough)) {
            try {
                manager.requestLocationUpdates(provider, 1000L, 0f, this, Looper.getMainLooper())
                running = true
            } catch (e: Exception) {
                Log.w("CarCam", "location from $provider", e)
            }
        }
        try {
            manager.registerGnssStatusCallback(satellites, main)
        } catch (e: Exception) {
            Log.w("CarCam", "satellite status", e)
        }
    }

    fun stop() {
        if (running) {
            manager.removeUpdates(this)
            manager.unregisterGnssStatusCallback(satellites)
        }
        running = false
    }

    /** Whether location is switched on in the phone at all. */
    val enabled get() = manager.isLocationEnabled

    /**
     * Starts listening afresh and asks the phone to fetch new time and satellite orbit data,
     * which speeds up a first lock. It cannot help where the signal itself is blocked.
     */
    fun refresh() {
        stop()
        namedAt = 0
        for (command in listOf("force_time_injection", "force_psds_injection", "force_xtra_injection")) {
            runCatching { manager.sendExtraCommand(LocationManager.GPS_PROVIDER, command, null) }
        }
        start()
        Journal.note(context, "location refreshed, switched on $enabled")
    }

    override fun onLocationChanged(location: Location) {
        // Below walking pace, GPS speed and direction are mostly noise.
        val speed = if (location.hasSpeed() && location.speed >= 0.8f) location.speed else 0f
        val fix =
            Fix(
                location.elapsedRealtimeNanos / 1_000_000, location.latitude, location.longitude, speed,
                if (location.hasBearing() && speed > 0f) location.bearing else null,
                if (location.hasAccuracy()) location.accuracy else Float.MAX_VALUE,
                approximate = location.provider != LocationManager.GPS_PROVIDER,
            )
        if (!chooser.accept(fix)) return
        onFix(fix)
        name(location.latitude, location.longitude)
    }

    private fun name(lat: Double, lon: Double) {
        val now = SystemClock.elapsedRealtime()
        if (!Geocoder.isPresent() || now - namedAt < 15_000) return
        if (namedAt != 0L && DriveStats.meters(namedLat, namedLon, lat, lon) < 80) return
        namedAt = now
        namedLat = lat
        namedLon = lon
        val geocoder = Geocoder(context, Locale.getDefault())
        fun deliver(list: List<android.location.Address>) {
            val a = list.firstOrNull() ?: return
            val text = listOfNotNull(a.thoroughfare, a.locality ?: a.subAdminArea).joinToString(", ")
            if (text.isNotEmpty()) main.post { onPlace(text) }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            geocoder.getFromLocation(lat, lon, 1) { deliver(it) }
        } else {
            thread {
                @Suppress("DEPRECATION")
                runCatching { deliver(geocoder.getFromLocation(lat, lon, 1).orEmpty()) }
            }
        }
    }

    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    @Deprecated("Called by Android 10")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
}
