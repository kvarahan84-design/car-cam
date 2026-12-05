package com.carcam.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager

/**
 * Where the car last was, kept on the phone, so that the map has somewhere sensible to show while
 * GPS is still searching. It is only ever shown as such: nothing treats it as where the car is.
 */
class LastSpot(private val context: Context) {
    private val store = context.getSharedPreferences("last_spot", Context.MODE_PRIVATE)
    private var savedAt = 0L

    /** The one remembered, or failing that whatever the phone itself last knew. */
    fun read(): Pair<Double, Double>? = runCatching {
        val parts = store.getString("at", null)!!.split(',')
        parts[0].toDouble() to parts[1].toDouble()
    }.getOrNull() ?: phones()

    private fun phones(): Pair<Double, Double>? = runCatching {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val manager = context.getSystemService(LocationManager::class.java)
        manager.allProviders.mapNotNull { manager.getLastKnownLocation(it) }
            .maxByOrNull { it.time }?.let { it.latitude to it.longitude }
    }.getOrNull() // nothing known

    /** Takes every reading and writes now and then. */
    fun keep(lat: Double, lon: Double, nowMs: Long) {
        if (savedAt != 0L && nowMs - savedAt < EVERY_MS) return
        savedAt = nowMs
        store.edit().putString("at", "$lat,$lon").apply()
    }

    private companion object {
        const val EVERY_MS = 10_000L
    }
}
