package com.carmode.app

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast

/**
 * HUD 화면. 열려 있는 동안 주행 서비스(GPS·블랙박스·차선)를 시작합니다.
 * 화면을 한 번 누르면 아래에 버튼(블랙박스·차선경고 켜기/끄기, 색상 등)이 5초 동안 나타납니다.
 */
class DriveActivity : Activity() {

    private lateinit var hud: HudView
    private lateinit var bar: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private var touchX = 0f
    private var touchY = 0f

    private val tick = object : Runnable {
        override fun run() {
            if (DriveState.finishRequested) {
                finish()
                return
            }
            hud.invalidate()
            handler.postDelayed(this, 200)
        }
    }
    private val hideBar = Runnable { bar.visibility = View.GONE }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DriveState.finishRequested = false
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Prefs.hudBright(this)) {
            val lp = window.attributes
            lp.screenBrightness = 1f
            window.attributes = lp
        }

        hud = HudView(this)
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xDD111111.toInt())
            visibility = View.GONE
        }
        val recBtn = addBtn("") {}
        recBtn.text = recLabel()
        recBtn.setOnClickListener {
            toggleOption("rec_enabled", Prefs.recEnabled(this))
            recBtn.text = recLabel()
            scheduleHide()
        }
        val ldwBtn = addBtn("") {}
        ldwBtn.text = ldwLabel()
        ldwBtn.setOnClickListener {
            toggleOption("ldw_enabled", Prefs.ldwEnabled(this))
            ldwBtn.text = ldwLabel()
            scheduleHide()
        }
        val colorBtn = addBtn("") {}
        colorBtn.text = colorLabel()
        colorBtn.setOnClickListener {
            Prefs.putInt(this, "hud_color", (Prefs.hudColor(this) + 1) % Prefs.HUD_COLORS.size)
            colorBtn.text = colorLabel()
            hud.invalidate()
            scheduleHide()
        }
        addBtn("이벤트 저장") {
            if (DriveState.recording) DriveService.markEvent(this)
            else Toast.makeText(this, "녹화 중이 아니에요", Toast.LENGTH_SHORT).show()
        }
        addBtn("카메라 보기") {
            DriveState.showPreview = !DriveState.showPreview
            if (!DriveState.showPreview) DriveState.preview = null
            else if (!DriveState.ldwActive) Toast.makeText(this, "차선경고가 꺼져 있어 영상이 없어요", Toast.LENGTH_LONG).show()
        }
        addBtn("종료") {
            DriveService.stop(this)
            finish()
        }
        addBtn("닫기") { finish() }

        val root = FrameLayout(this)
        root.addView(hud, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(
            bar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ),
        )
        // 주행거리 부분을 누르면 ODO/DAY/NOW 전환, 다른 곳을 누르면 버튼 표시
        hud.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) { touchX = e.x; touchY = e.y }
            false
        }
        hud.setOnClickListener {
            if (hud.isTripArea(touchX, touchY)) {
                hud.nextTripMode()
            } else {
                bar.visibility = View.VISIBLE
                scheduleHide()
            }
        }
        setContentView(root)
        startWithPermissions()
    }

    private fun recLabel() = if (Prefs.recEnabled(this)) "블랙박스 켜짐" else "블랙박스 꺼짐"
    private fun ldwLabel() = if (Prefs.ldwEnabled(this)) "차선경고 켜짐" else "차선경고 꺼짐"
    private fun colorLabel() = "색상: " + Prefs.HUD_COLORS[Prefs.hudColor(this).coerceIn(0, Prefs.HUD_COLORS.size - 1)]

    /** 블랙박스·차선경고 켜기/끄기: 바로 카메라에 반영 */
    private fun toggleOption(key: String, current: Boolean) {
        val on = !current
        Prefs.putBool(this, key, on)
        if (on && !DriveService.granted(this, Manifest.permission.CAMERA)) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 11)
            return
        }
        if (DriveService.running) DriveService.reload(this) else startService()
        Toast.makeText(this, if (on) "켰어요" else "껐어요", Toast.LENGTH_SHORT).show()
    }

    private fun addBtn(label: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.setOnClickListener {
            onClick()
            scheduleHide()
        }
        bar.addView(b)
        return b
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideBar)
        handler.postDelayed(hideBar, 5000)
    }

    private fun startWithPermissions() {
        val need = ArrayList<String>()
        val camWanted = Prefs.recEnabled(this) || Prefs.ldwEnabled(this)
        if (camWanted && !DriveService.granted(this, Manifest.permission.CAMERA)) need.add(Manifest.permission.CAMERA)
        if (!DriveService.granted(this, Manifest.permission.ACCESS_FINE_LOCATION)) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION)
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Prefs.recAudio(this) && !DriveService.granted(this, Manifest.permission.RECORD_AUDIO)) {
            need.add(Manifest.permission.RECORD_AUDIO)
        }
        if (need.isEmpty()) startService() else requestPermissions(need.toTypedArray(), 10)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        startService()
    }

    private fun startService() {
        val cam = DriveService.granted(this, Manifest.permission.CAMERA)
        val loc = DriveService.granted(this, Manifest.permission.ACCESS_FINE_LOCATION)
        if (!cam && !loc) {
            Toast.makeText(this, "카메라나 위치 권한이 있어야 시작할 수 있어요", Toast.LENGTH_LONG).show()
            return
        }
        DriveService.start(this)
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
