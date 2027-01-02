package com.carmode.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

/**
 * 항상 떠 있으면서 충전 연결/해제(= 시동 켜짐/꺼짐)를 감지하는 서비스.
 * 폰 역할이면 목적지 전달 서버도 돌리고, 태블릿 역할이면 차량 모드 중에 폰에 목적지를 물어봅니다.
 */
class CarService : Service() {

    companion object {
        private const val TAG = "CarMode"
        private const val CH = "carmode"
        private const val NID = 1
        const val ACTION_START_CAR = "com.carmode.app.START_CAR"
        const val ACTION_STOP_CAR = "com.carmode.app.STOP_CAR"
        const val ACTION_REFRESH = "com.carmode.app.REFRESH"
        const val EXTRA_FROM_BOOT = "from_boot"

        fun start(c: Context, action: String? = null, fromBoot: Boolean = false) {
            val i = Intent(c, CarService::class.java).putExtra(EXTRA_FROM_BOOT, fromBoot)
            if (action != null) i.action = action
            try {
                c.startForegroundService(i)
            } catch (e: Exception) {
                Log.w(TAG, "서비스 시작 실패", e)
            }
        }

        fun plugType(c: Context): Int {
            val b = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            return b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        }

        fun plugName(t: Int) = when (t) {
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_AC -> "AC (어댑터/시거잭)"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "무선"
            0 -> "충전 안 함"
            else -> "기타($t)"
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var server: RelayServer? = null
    private var poller: RelayPoller? = null

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_POWER_CONNECTED -> onPower(true)
                Intent.ACTION_POWER_DISCONNECTED -> onPower(false)
            }
        }
    }

    private val onRunnable = Runnable { if (chargerMatches()) enterCar() }
    private val offRunnable = Runnable { if (plugType(this) == 0) exitCar() }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startFg()
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(powerReceiver, f, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(powerReceiver, f)
        }
        applyRole()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startFg()
        when (intent?.action) {
            ACTION_START_CAR -> enterCar()
            ACTION_STOP_CAR -> exitCar()
            ACTION_REFRESH -> applyRole()
        }
        // 차 시동과 함께 기기가 켜진 경우: 이미 충전 중이면 차량 모드로
        if (intent?.getBooleanExtra(EXTRA_FROM_BOOT, false) == true && Prefs.enabled(this)) {
            handler.removeCallbacks(onRunnable)
            handler.postDelayed(onRunnable, Prefs.onDelay(this) * 1000L + 2000L)
        }
        return START_STICKY
    }

    private fun onPower(connected: Boolean) {
        if (!Prefs.enabled(this)) return
        if (connected) {
            // 시동 걸 때 잠깐 끊겼다 다시 들어온 경우 → 꺼짐 처리 취소
            handler.removeCallbacks(offRunnable)
            if (!Prefs.carMode(this)) {
                handler.removeCallbacks(onRunnable)
                handler.postDelayed(onRunnable, Prefs.onDelay(this) * 1000L)
            }
        } else {
            handler.removeCallbacks(onRunnable)
            if (Prefs.carMode(this)) {
                handler.removeCallbacks(offRunnable)
                handler.postDelayed(offRunnable, Prefs.offDelay(this) * 1000L)
            }
        }
    }

    private fun chargerMatches(): Boolean {
        val t = plugType(this)
        if (t == 0) return false
        return when (Prefs.chargerFilter(this)) {
            1 -> t == BatteryManager.BATTERY_PLUGGED_USB
            2 -> t == BatteryManager.BATTERY_PLUGGED_AC
            3 -> t != BatteryManager.BATTERY_PLUGGED_WIRELESS
            else -> true
        }
    }

    private fun enterCar() {
        handler.removeCallbacks(onRunnable)
        handler.removeCallbacks(offRunnable)
        Prefs.setCarMode(this, true)
        updateNotif()
        try {
            startActivity(
                Intent(this, LaunchActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
        } catch (e: Exception) {
            Log.w(TAG, "실행 화면 시작 실패 (다른 앱 위에 표시 권한 확인)", e)
        }
        if (Prefs.role(this) == Prefs.ROLE_TABLET || Prefs.role(this) == Prefs.ROLE_HUD) startPoller()
    }

    private fun exitCar() {
        handler.removeCallbacks(onRunnable)
        handler.removeCallbacks(offRunnable)
        Prefs.setCarMode(this, false)
        updateNotif()
        if (Prefs.role(this) != Prefs.ROLE_HUD) stopPoller()
        Actions.carOff(this)
    }

    private fun applyRole() {
        val role = Prefs.role(this)
        if (role == Prefs.ROLE_PHONE) {
            if (server == null) server = RelayServer(applicationContext).also { it.start() }
        } else {
            server?.stop(); server = null
        }
        // 태블릿은 차량 모드일 때만, HUD 폰은 항상(목적지가 오면 HUD를 띄워야 하므로) 물어봄
        if ((role == Prefs.ROLE_TABLET && Prefs.carMode(this)) || role == Prefs.ROLE_HUD) startPoller() else stopPoller()
        updateNotif()
    }

    private fun startPoller() {
        if (poller == null) poller = RelayPoller(applicationContext).also { it.start() }
    }

    private fun stopPoller() {
        poller?.stop(); poller = null
    }

    override fun onDestroy() {
        try { unregisterReceiver(powerReceiver) } catch (_: Exception) { }
        handler.removeCallbacksAndMessages(null)
        server?.stop(); server = null
        stopPoller()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH, "시동 감지", NotificationManager.IMPORTANCE_MIN)
        )
    }

    private fun buildNotif(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val role = when (Prefs.role(this)) {
            Prefs.ROLE_PHONE -> " · 목적지 보내기 준비됨"
            Prefs.ROLE_TABLET -> " · 목적지 받기"
            Prefs.ROLE_HUD -> " · HUD 폰 (목적지 받기)"
            else -> ""
        }
        return Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .setContentTitle(if (Prefs.carMode(this)) "차량 모드 켜짐" else "시동 감지 대기 중")
            .setContentText("충전 연결 = 시동 켜짐$role")
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun startFg() {
        val n = buildNotif()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NID, n)
        }
    }

    private fun updateNotif() {
        getSystemService(NotificationManager::class.java).notify(NID, buildNotif())
    }
}
