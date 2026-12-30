package com.carmode.app

import android.content.Context
import android.graphics.Bitmap

/** 주행 중 상태. 서비스가 채우고 HUD 화면이 0.2초마다 읽어서 그립니다. */
object DriveState {
    @Volatile var speedKmh = 0f
    @Volatile var maxKmh = 0f
    @Volatile var avgKmh = 0f
    @Volatile var tripKm = 0.0
    @Volatile var movingKm = 0.0
    @Volatile var movingSec = 0.0
    @Volatile var gpsFix = false

    @Volatile var recording = false
    @Volatile var recError: String? = null
    @Volatile var eventUntil = 0L

    @Volatile var ldwActive = false
    @Volatile var ldwNote: String? = null
    @Volatile var lane: LaneDetector.Result = LaneDetector.Result.NONE
    @Volatile var laneWarnUntil = 0L
    @Volatile var laneWarnSide = 0
    @Volatile var showPreview = false
    @Volatile var preview: Bitmap? = null

    @Volatile var navText: String? = null
    @Volatile var navTime = 0L

    @Volatile var batteryPct = -1
    @Volatile var charging = false
    @Volatile var tempC = 0f

    @Volatile var finishRequested = false

    fun loadTrip(c: Context) {
        val sp = Prefs.sp(c)
        tripKm = Double.fromBits(sp.getLong("trip_km", 0.0.toRawBits()))
        movingKm = Double.fromBits(sp.getLong("trip_mkm", 0.0.toRawBits()))
        movingSec = Double.fromBits(sp.getLong("trip_msec", 0.0.toRawBits()))
        maxKmh = sp.getFloat("trip_max", 0f)
        avgKmh = if (movingSec > 30) (movingKm / (movingSec / 3600.0)).toFloat() else 0f
    }

    fun saveTrip(c: Context) {
        Prefs.sp(c).edit()
            .putLong("trip_km", tripKm.toRawBits())
            .putLong("trip_mkm", movingKm.toRawBits())
            .putLong("trip_msec", movingSec.toRawBits())
            .putFloat("trip_max", maxKmh)
            .apply()
    }

    fun resetTrip(c: Context) {
        tripKm = 0.0; movingKm = 0.0; movingSec = 0.0; maxKmh = 0f; avgKmh = 0f
        saveTrip(c)
    }
}
