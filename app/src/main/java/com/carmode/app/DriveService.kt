package com.carmode.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.UseCase
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.sqrt

/**
 * 주행 서비스: GPS 속도·주행거리, 블랙박스 녹화(분할·충격 보관), 차선이탈 경고.
 * 카메라는 화면이 앞에 있을 때(HUD 화면) 시작해야 해서 DriveActivity가 띄웁니다.
 */
class DriveService : LifecycleService() {

    companion object {
        private const val TAG = "CarMode"
        private const val CH = "carmode_drive"
        private const val NID = 2
        const val ACTION_STOP = "com.carmode.app.DRIVE_STOP"
        const val ACTION_EVENT = "com.carmode.app.DRIVE_EVENT"
        const val ACTION_RELOAD = "com.carmode.app.DRIVE_RELOAD"
        @Volatile var running = false

        fun granted(c: Context, p: String) =
            ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

        fun start(c: Context) {
            try {
                ContextCompat.startForegroundService(c, Intent(c, DriveService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "주행 서비스 시작 실패", e)
            }
        }

        fun stop(c: Context) {
            if (!running) return
            try {
                c.startService(Intent(c, DriveService::class.java).setAction(ACTION_STOP))
            } catch (e: Exception) {
                c.stopService(Intent(c, DriveService::class.java))
            }
        }

        /** 블랙박스·차선경고 켜기/끄기를 바로 반영 */
        fun reload(c: Context) {
            if (!running) return
            try {
                c.startService(Intent(c, DriveService::class.java).setAction(ACTION_RELOAD))
            } catch (_: Exception) { }
        }

        fun markEvent(c: Context) {
            if (!running) return
            try {
                c.startService(Intent(c, DriveService::class.java).setAction(ACTION_EVENT))
            } catch (_: Exception) { }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var active = true
    private var fgOk = false

    // 카메라·녹화
    private var camStarted = false
    private var cameraProvider: ProcessCameraProvider? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var lastFile: File? = null
    private var lockOnFinalize = 0
    private var segStartedAt = 0L
    private var failCount = 0
    private var pendingRebind = false
    private var turnDetector: TurnSignalDetector? = null

    private fun wantTurnDetect() = Prefs.ldwEnabled(this) && Prefs.turnDetect(this)

    /** 깜빡이 소리 감지 켜기/끄기 (설정에 맞춤) */
    private fun syncTurnDetector() {
        val want = active && wantTurnDetect() && granted(this, Manifest.permission.RECORD_AUDIO)
        if (want && turnDetector == null) {
            val d = TurnSignalDetector(Prefs.turnSens(this))
            if (d.start()) turnDetector = d
        } else if (!want && turnDetector != null) {
            turnDetector?.stop()
            turnDetector = null
        }
        DriveState.turnDetectOn = turnDetector != null
    }
    private val segRunnable = Runnable { recording?.stop() }

    // 차선
    private var analysisExecutor: ExecutorService? = null
    private val detector = LaneDetector()
    private var lastAnalysis = 0L
    private var lastCarDetect = 0L
    private var vdet: VehicleDetector? = null
    private var vdetTried = false
    private val fcw = ForwardCollision()
    private var lastFcwBeep = 0L
    private var frameNo = 0
    private var departStreak = 0
    private var departSign = 0
    private var lastWarn = 0L
    private var tone: ToneGenerator? = null

    // 충격
    private var startedAt = 0L
    private var lastImpact = 0L
    private var gThreshold = 1.5f
    private val gravity = FloatArray(3)

    // GPS
    private var locStarted = false
    private var lastLoc: Location? = null
    private var lastFixAt = 0L
    private var lastSave = 0L

    override fun onCreate() {
        super.onCreate()
        running = true
        startedAt = SystemClock.elapsedRealtime()
        DriveState.finishRequested = false
        DriveState.recError = null
        DriveState.startDrive(this)
        createChannel()
        fgOk = startFg()
        if (!fgOk) {
            stopSelf()
            return
        }
        gThreshold = Prefs.gThreshold(this)
        tone = try { ToneGenerator(AudioManager.STREAM_MUSIC, 100) } catch (e: Exception) { null }
        registerBattery()
        startSensors()
        startLocation()
        startCameraIfAllowed()
        syncTurnDetector()
        handler.post(gpsWatch)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> shutdown()
            ACTION_EVENT -> impact(true)
            ACTION_RELOAD -> reloadCamera()
            else -> if (fgOk && active) {
                // 권한이 새로 허용됐으면 그만큼 더 켭니다
                startFg()
                startLocation()
                startCameraIfAllowed()
                syncTurnDetector()
            }
        }
        return START_NOT_STICKY
    }

    // ---------- 포그라운드 ----------

    private fun startFg(): Boolean {
        val cam = granted(this, Manifest.permission.CAMERA)
        val loc = granted(this, Manifest.permission.ACCESS_FINE_LOCATION)
        val mic = (Prefs.recAudio(this) || wantTurnDetect()) && granted(this, Manifest.permission.RECORD_AUDIO)
        val n = buildNotif()
        return try {
            if (Build.VERSION.SDK_INT >= 30) {
                var t = 0
                if (cam) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                if (loc) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                if (mic) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                if (t == 0) {
                    DriveState.recError = "카메라·위치 권한이 없어요"
                    return false
                }
                startForeground(NID, n, t)
            } else {
                startForeground(NID, n)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "포그라운드 시작 실패", e)
            DriveState.recError = "권한 문제로 시작하지 못했어요"
            false
        }
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CH, "HUD·블랙박스", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotif(): Notification {
        val pi = PendingIntent.getActivity(
            this, 1, Intent(this, DriveActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("카모드 주행 중")
            .setContentText(if (Prefs.recEnabled(this)) "블랙박스 녹화 · HUD" else "HUD")
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    // ---------- 배터리 ----------

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level >= 0 && scale > 0) DriveState.batteryPct = level * 100 / scale
            DriveState.charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            DriveState.tempC = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
        }
    }

    private fun registerBattery() {
        val f = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(batteryReceiver, f, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(batteryReceiver, f)
        }
    }

    // ---------- GPS ----------

    private val locListener = object : LocationListener {
        override fun onLocationChanged(location: Location) = onLoc(location)
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private fun startLocation() {
        if (locStarted || !granted(this, Manifest.permission.ACCESS_FINE_LOCATION)) return
        val lm = getSystemService(LocationManager::class.java) ?: return
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, locListener, Looper.getMainLooper())
            locStarted = true
        } catch (e: Exception) {
            Log.w(TAG, "GPS 시작 실패", e)
        }
    }

    private fun onLoc(loc: Location) {
        val now = SystemClock.elapsedRealtime()
        lastFixAt = now
        DriveState.gpsFix = true
        var kmh = if (loc.hasSpeed()) loc.speed * 3.6f else 0f
        if (kmh < 3f) kmh = 0f
        DriveState.speedKmh = kmh

        val prev = lastLoc
        if (prev != null && loc.accuracy < 30f && kmh > 0f) {
            val d = prev.distanceTo(loc)
            val dt = (loc.time - prev.time) / 1000.0
            if (d < 300f && dt > 0.0 && dt < 10.0) DriveState.addDistance(d / 1000.0, dt)
        }
        lastLoc = loc
        if (kmh > DriveState.maxKmh) DriveState.maxKmh = kmh

        // 제한속도·단속카메라
        try { SpeedLimit.onLocation(this, loc, kmh) } catch (e: Exception) { Log.w(TAG, "제한속도", e) }
        speedAlerts(kmh, now)
        if (now - lastSave > 10_000) {
            lastSave = now
            DriveState.saveTrip(this)
        }
    }

    private var camAnnounced = false
    private var lastOverBeep = 0L

    /** 카메라 600m 안에 들어오면 한 번 알림, 350m 안에서 제한속도를 넘으면 2초마다 경고음 */
    private fun speedAlerts(kmh: Float, now: Long) {
        if (!Prefs.bool(this, "speed_beep", true)) return
        val cd = DriveState.camDistM
        if (cd < 0) {
            camAnnounced = false
            return
        }
        if (cd <= 600 && !camAnnounced) {
            camAnnounced = true
            try { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 250) } catch (_: Exception) { }
        }
        val lim = DriveState.camLimit
        if (cd <= 350 && lim > 0 && kmh > lim && now - lastOverBeep > 2000) {
            lastOverBeep = now
            try { tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 400) } catch (_: Exception) { }
        }
    }

    private val gpsWatch = object : Runnable {
        override fun run() {
            if (SystemClock.elapsedRealtime() - lastFixAt > 5000) {
                DriveState.gpsFix = false
                DriveState.speedKmh = 0f
                DriveState.camDistM = -1
            }
            handler.postDelayed(this, 1000)
        }
    }

    // ---------- 충격 감지 ----------

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val v = e.values
            val x: Float
            val y: Float
            val z: Float
            if (e.sensor.type == Sensor.TYPE_LINEAR_ACCELERATION) {
                x = v[0]; y = v[1]; z = v[2]
            } else {
                for (i in 0..2) gravity[i] = 0.9f * gravity[i] + 0.1f * v[i]
                x = v[0] - gravity[0]; y = v[1] - gravity[1]; z = v[2] - gravity[2]
            }
            val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
            if (g >= gThreshold) handler.post { impact(false) }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private fun startSensors() {
        val sm = getSystemService(SensorManager::class.java) ?: return
        val s = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
            ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return
        sm.registerListener(sensorListener, s, SensorManager.SENSOR_DELAY_GAME)
    }

    private fun impact(manual: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!manual && (now - startedAt < 8000 || now - lastImpact < 10_000)) return
        lastImpact = now
        if (recording == null) return
        // 직전 파일 + 지금 파일 보관. 파일 끝 무렵이면 다음 파일까지 보관
        lastFile?.let { if (Storage.lock(this, it)) lastFile = null }
        val segMs = Prefs.segMinutes(this) * 60_000L
        lockOnFinalize = if (now - segStartedAt > segMs - 20_000) 2 else 1
        DriveState.eventUntil = System.currentTimeMillis() + 4000
        try { tone?.startTone(ToneGenerator.TONE_PROP_ACK, 300) } catch (_: Exception) { }
    }

    // ---------- 카메라 ----------

    private fun startCameraIfAllowed() {
        if (camStarted || !active) return
        if (!granted(this, Manifest.permission.CAMERA)) return
        if (!Prefs.recEnabled(this) && !Prefs.ldwEnabled(this)) return
        camStarted = true
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                bindCamera(provider)
            } catch (e: Exception) {
                Log.w(TAG, "카메라 열기 실패", e)
                DriveState.recError = "카메라를 열 수 없어요"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera(provider: ProcessCameraProvider) {
        if (!active) return
        provider.unbindAll()

        var vc: VideoCapture<Recorder>? = null
        if (Prefs.recEnabled(this)) {
            val quality = if (Prefs.recQuality(this) == 1) Quality.HD else Quality.FHD
            val recorder = Recorder.Builder()
                .setQualitySelector(
                    QualitySelector.from(quality, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))
                )
                .build()
            vc = VideoCapture.withOutput(recorder)
        }

        var analysis: ImageAnalysis? = null
        if (Prefs.ldwEnabled(this)) {
            @Suppress("DEPRECATION")
            val a = ImageAnalysis.Builder()
                .setTargetResolution(Size(640, 480))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            val ex = Executors.newSingleThreadExecutor()
            analysisExecutor = ex
            a.setAnalyzer(ex) { img -> analyze(img) }
            analysis = a
        }

        val sel = CameraSelector.DEFAULT_BACK_CAMERA
        val cases = ArrayList<UseCase>()
        if (vc != null) cases.add(vc)
        if (analysis != null) cases.add(analysis)
        if (cases.isEmpty()) return

        try {
            provider.bindToLifecycle(this, sel, *cases.toTypedArray())
        } catch (e: Exception) {
            Log.w(TAG, "카메라 연결 실패(전체)", e)
            if (vc != null && analysis != null) {
                // 녹화와 분석을 동시에 못 하는 기기 → 녹화만
                try {
                    provider.bindToLifecycle(this, sel, vc)
                    analysis = null
                    DriveState.ldwNote = "이 기기는 녹화와 차선 인식을 동시에 못 해서 녹화만 해요"
                } catch (e2: Exception) {
                    DriveState.recError = "카메라 연결 실패"
                    return
                }
            } else {
                DriveState.recError = "카메라 연결 실패"
                return
            }
        }
        videoCapture = vc
        DriveState.ldwActive = analysis != null
        if (vc != null) startSegment()
    }

    /** 설정이 바뀌면 녹화 파일을 마무리한 뒤 카메라를 다시 연결 */
    private fun reloadCamera() {
        if (!active) return
        turnDetector?.stop(); turnDetector = null
        startFg()
        syncTurnDetector()
        handler.removeCallbacks(segRunnable)
        val r = recording
        if (r != null) {
            pendingRebind = true
            r.stop()
        } else {
            rebindNow()
        }
    }

    private fun rebindNow() {
        analysisExecutor?.shutdown()
        analysisExecutor = null
        videoCapture = null
        DriveState.ldwActive = false
        DriveState.ldwNote = null
        DriveState.lane = LaneDetector.Result.NONE
        DriveState.preview = null
        DriveState.recError = null
        val p = cameraProvider
        if (p == null) {
            camStarted = false
            startCameraIfAllowed()
        } else if (!Prefs.recEnabled(this) && !Prefs.ldwEnabled(this)) {
            p.unbindAll()
            DriveState.recording = false
        } else {
            bindCamera(p)
        }
    }

    // ---------- 녹화 ----------

    private fun startSegment() {
        val vc = videoCapture ?: return
        if (!active) return
        Storage.cleanup(this, Prefs.recCapGb(this) * 1024L * 1024L * 1024L)
        val f = Storage.newSegmentFile(this)
        var pending = vc.output.prepareRecording(this, FileOutputOptions.Builder(f).build())
        if (Prefs.recAudio(this) && granted(this, Manifest.permission.RECORD_AUDIO)) {
            try { pending = pending.withAudioEnabled() } catch (e: SecurityException) { }
        }
        segStartedAt = SystemClock.elapsedRealtime()
        try {
            recording = pending.start(ContextCompat.getMainExecutor(this)) { ev -> onRecEvent(ev, f) }
            DriveState.recording = true
            DriveState.recError = null
            handler.removeCallbacks(segRunnable)
            handler.postDelayed(segRunnable, Prefs.segMinutes(this) * 60_000L)
        } catch (e: Exception) {
            Log.w(TAG, "녹화 시작 실패", e)
            DriveState.recording = false
            DriveState.recError = "녹화를 시작하지 못했어요"
        }
    }

    private fun onRecEvent(ev: VideoRecordEvent, f: File) {
        if (ev !is VideoRecordEvent.Finalize) return
        handler.removeCallbacks(segRunnable)
        recording = null
        DriveState.recording = false
        val shortRun = SystemClock.elapsedRealtime() - segStartedAt < 3000

        if (ev.hasError()) {
            Log.w(TAG, "녹화 종료 오류 ${ev.error}", ev.cause)
            if (f.exists() && f.length() < 1024) f.delete()
        }
        if (f.exists()) {
            if (lockOnFinalize > 0) {
                lockOnFinalize--
                Storage.lock(this, f)
                lastFile = null
            } else {
                lastFile = f
            }
        }

        if (!active) {
            stopSelf()
            return
        }
        if (pendingRebind) {
            pendingRebind = false
            rebindNow()
            return
        }
        if (ev.hasError() && shortRun) {
            // 바로 실패하면 잠시 쉬었다 다시 (최대 5번)
            failCount++
            if (failCount >= 5) {
                DriveState.recError = "녹화가 계속 실패해요 (카메라를 다른 앱이 쓰는지 확인)"
                return
            }
            handler.postDelayed({ startSegment() }, 3000)
        } else {
            failCount = 0
            startSegment()
        }
    }

    // ---------- 차선 ----------

    private fun analyze(img: ImageProxy) {
        try {
            val now = SystemClock.elapsedRealtime()
            if (now - lastAnalysis < 100) return
            if (DriveState.tempC >= 46f) {
                DriveState.ldwNote = "기기가 뜨거워서 차선 인식을 잠시 멈췄어요"
                DriveState.lane = LaneDetector.Result.NONE
                return
            }
            lastAnalysis = now
            detector.centerX = 0.5f + Prefs.int(this, "ldw_center", 0) / 100f
            detector.threshold = Prefs.ldwThreshold(this)
            val p = img.planes[0]
            val r = detector.process(
                p.buffer, p.rowStride, p.pixelStride,
                img.width, img.height, img.imageInfo.rotationDegrees,
            )
            DriveState.lane = r
            detectCars(img, r, now)
            if (DriveState.ldwNote?.startsWith("기기가 뜨거워서") == true) DriveState.ldwNote = null
            frameNo++
            if (DriveState.showPreview && frameNo % 3 == 0) DriveState.preview = detector.previewBitmap()
            onLane(r)
        } catch (e: Exception) {
            Log.w(TAG, "차선 분석 오류", e)
        } finally {
            img.close()
        }
    }

    /** 0.25초마다 앞차 찾기 (차선 인식과 같은 카메라 영상 사용) */
    private fun detectCars(img: ImageProxy, r: LaneDetector.Result, now: Long) {
        if (DriveState.demoCars) return
        if (!Prefs.bool(this, "car_detect", true) || DriveState.tempC >= 44f) {
            DriveState.vehicles = emptyList()
            return
        }
        if (now - lastCarDetect < 250) return
        lastCarDetect = now
        if (!vdetTried) {
            vdetTried = true
            vdet = VehicleDetector(this)
        }
        val d = vdet ?: return
        if (!d.ok) return
        try {
            val upright = img.toBitmap().rotated(img.imageInfo.rotationDegrees)
            val off = r.offset ?: 0f
            val found = d.detect(upright).mapNotNull { (kind, bx) ->
                VehicleGeom.place(bx[0], bx[1], bx[2], bx[3], kind, detector.centerX, off)
            }
            DriveState.vehicles = VehicleGeom.tidy(found)
            DriveState.vehiclesTime = System.currentTimeMillis()
            checkCollision(found)
        } catch (e: Throwable) {
            Log.w(TAG, "앞차 인식 오류", e)
        }
    }

    /** 전방 추돌 경고: 위험하면 빨간 표시 + 빠른 삐삐삐 (2.5초에 한 번까지) */
    private fun checkCollision(found: List<Vehicle>) {
        if (!Prefs.bool(this, "fcw", true)) { fcw.reset(); return }
        fcw.ttcLimit = when (Prefs.int(this, "fcw_level", 1)) { 0 -> 3.0f; 2 -> 1.9f; else -> 2.4f }
        val nearest = found.filter { it.lane == 0 }.minOfOrNull { it.distM }
        val now = System.currentTimeMillis()
        if (!fcw.update(nearest, DriveState.speedKmh, now)) return
        DriveState.fcwUntil = now + 1500
        if (now - lastFcwBeep < 2500) return
        lastFcwBeep = now
        Thread {
            repeat(3) {
                try { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 110) } catch (_: Exception) { }
                Thread.sleep(170)
            }
        }.start()
    }

    private fun onLane(r: LaneDetector.Result) {
        val signaling = System.currentTimeMillis() < DriveState.turnSignalUntil
        if (r.departure == 0 || signaling || DriveState.speedKmh < Prefs.ldwSpeed(this)) {
            departStreak = 0
            return
        }
        if (r.departure == departSign) departStreak++ else {
            departSign = r.departure
            departStreak = 1
        }
        val now = SystemClock.elapsedRealtime()
        if (departStreak >= 3 && now - lastWarn > 4000) {
            lastWarn = now
            DriveState.laneWarnSide = r.departure
            DriveState.laneWarnUntil = System.currentTimeMillis() + 2000
            try { tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 700) } catch (_: Exception) { }
        }
    }

    // ---------- 종료 ----------

    private fun shutdown() {
        active = false
        handler.removeCallbacks(segRunnable)
        val r = recording
        if (r != null) {
            r.stop()  // 파일 마무리 후 onRecEvent에서 stopSelf
            handler.postDelayed({ stopSelf() }, 4000)
        } else {
            stopSelf()
        }
    }

    override fun onDestroy() {
        running = false
        active = false
        handler.removeCallbacksAndMessages(null)
        try { recording?.stop() } catch (_: Exception) { }
        try { cameraProvider?.unbindAll() } catch (_: Exception) { }
        analysisExecutor?.shutdown()
        try { getSystemService(LocationManager::class.java)?.removeUpdates(locListener) } catch (_: Exception) { }
        try { getSystemService(SensorManager::class.java)?.unregisterListener(sensorListener) } catch (_: Exception) { }
        try { unregisterReceiver(batteryReceiver) } catch (_: Exception) { }
        turnDetector?.stop(); turnDetector = null
        DriveState.turnDetectOn = false
        tone?.release()
        DriveState.saveTrip(this)
        DriveState.recording = false
        DriveState.gpsFix = false
        DriveState.speedKmh = 0f
        DriveState.ldwActive = false
        DriveState.lane = LaneDetector.Result.NONE
        DriveState.preview = null
        DriveState.vehicles = emptyList()
        vdet?.close(); vdet = null
        super.onDestroy()
    }
}
