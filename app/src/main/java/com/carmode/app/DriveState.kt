package com.carmode.app

import android.content.Context
import android.graphics.Bitmap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 주행 중 상태. 서비스가 채우고 HUD 화면이 0.2초마다 읽어서 그립니다. */
object DriveState {
    @Volatile var speedKmh = 0f
    @Volatile var maxKmh = 0f
    @Volatile var avgKmh = 0f
    /** ODO: 누적 전체, DAY: 오늘, NOW: 이번 주행(시동부터) */
    @Volatile var odoKm = 0.0
    @Volatile var dayKm = 0.0
    @Volatile var dayDate = ""
    @Volatile var nowKm = 0.0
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
    /** 깜빡이 소리가 들린 뒤 이 시각까지는 차선경고를 하지 않음 */
    @Volatile var turnSignalUntil = 0L
    @Volatile var turnDetectOn = false
    /** 앞차 인식 결과 (vehiclesTime 이후 0.8초 동안만 유효) */
    @Volatile var vehicles: List<Vehicle> = emptyList()
    @Volatile var vehiclesTime = 0L
    /** 자동 시험용: 가짜 앞차를 고정해서 보여줌 */
    @Volatile var demoCars = false
    /** 전방 추돌 경고를 이 시각까지 화면에 표시 */
    @Volatile var fcwUntil = 0L
    @Volatile var showPreview = false
    @Volatile var preview: Bitmap? = null

    /** 제한속도 (0 = 모름), 단속카메라까지 거리(m, -1 = 없음) */
    @Volatile var limitKmh = 0
    @Volatile var limitFromCam = false
    @Volatile var camDistM = -1
    @Volatile var camLimit = 0

    @Volatile var navText: String? = null
    /** 남은 거리 · 도착 시간 */
    @Volatile var navInfo: String? = null
    @Volatile var navTime = 0L

    @Volatile var batteryPct = -1
    @Volatile var charging = false
    @Volatile var tempC = 0f

    @Volatile var finishRequested = false

    private fun today() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    /** 저장된 ODO·DAY를 불러오고, 이번 주행(NOW·최고·평균)은 0부터 시작 */
    fun startDrive(c: Context) {
        val sp = Prefs.sp(c)
        clearTestDestination(c)
        odoKm = Double.fromBits(sp.getLong("odo_km", 0.0.toRawBits()))
        dayDate = sp.getString("day_date", "") ?: ""
        dayKm = if (dayDate == today()) Double.fromBits(sp.getLong("day_km", 0.0.toRawBits())) else 0.0
        dayDate = today()
        nowKm = 0.0; movingSec = 0.0; maxKmh = 0f; avgKmh = 0f
    }

    /** 이동 거리 더하기 (날짜가 바뀌면 DAY는 0부터) */
    fun addDistance(km: Double, sec: Double) {
        val t = today()
        if (t != dayDate) { dayDate = t; dayKm = 0.0 }
        odoKm += km; dayKm += km; nowKm += km
        movingSec += sec
        if (movingSec > 30) avgKmh = (nowKm / (movingSec / 3600.0)).toFloat()
    }

    fun saveTrip(c: Context) {
        Prefs.sp(c).edit()
            .putLong("odo_km", odoKm.toRawBits())
            .putLong("day_km", dayKm.toRawBits())
            .putString("day_date", dayDate)
            .apply()
    }

    /** 설정 화면의 '테스트 목적지(서울역)'가 남아 있으면 지움 */
    fun clearTestDestination(c: Context) {
        val sp = Prefs.sp(c)
        for (k in listOf("pending", "last_dest")) {
            val t = sp.getString("${k}_text", "") ?: ""
            if (t.startsWith("서울역\n서울 용산구 한강대로 405")) {
                sp.edit().remove("${k}_text").putLong("${k}_id", 0).apply()
            }
        }
    }

    fun resetOdo(c: Context) {
        odoKm = 0.0
        Prefs.sp(c).edit().putLong("odo_km", 0.0.toRawBits()).apply()
    }
}
