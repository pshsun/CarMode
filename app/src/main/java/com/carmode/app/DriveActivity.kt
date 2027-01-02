package com.carmode.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * HUD 화면. 열려 있는 동안 주행 서비스(GPS·블랙박스·차선)를 시작합니다.
 * 화면을 한 번 누르면 아래에 버튼(블랙박스·차선경고 켜기/끄기, 색상 등)이 5초 동안 나타납니다.
 */
class DriveActivity : Activity() {

    private lateinit var hud: HudView
    private lateinit var bar: LinearLayout
    private lateinit var row1: LinearLayout
    private lateinit var row2: LinearLayout
    private lateinit var recBtn: TextView
    private lateinit var ldwBtn: TextView
    private lateinit var colorBtn: TextView
    private lateinit var eventBtn: TextView
    private lateinit var camBtn: TextView
    private lateinit var exitBtn: TextView
    private lateinit var settingsBtn: TextView
    private lateinit var closeBtn: TextView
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
            handler.postDelayed(this, 100)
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
        // 4×2: 윗줄 녹화·차선·색상·숨기기, 아랫줄 이벤트·카메라·설정·주행 종료
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            visibility = View.GONE
        }
        row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar.addView(row1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val lp2 = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp2.setMargins(0, dp(6), 0, 0)
        bar.addView(row2, lp2)
        recBtn = makeBtn(row1) { toggleOption("rec_enabled", Prefs.recEnabled(this)) }
        ldwBtn = makeBtn(row1) { toggleOption("ldw_enabled", Prefs.ldwEnabled(this)) }
        colorBtn = makeBtn(row1) {
            Prefs.putInt(this, "hud_color", (Prefs.hudColor(this) + 1) % Prefs.HUD_COLORS.size)
            hud.invalidate()
        }
        eventBtn = makeBtn(row2) {
            if (DriveState.recording) DriveService.markEvent(this)
            else Toast.makeText(this, "녹화 중이 아니에요", Toast.LENGTH_SHORT).show()
        }
        camBtn = makeBtn(row2) {
            DriveState.showPreview = !DriveState.showPreview
            if (!DriveState.showPreview) DriveState.preview = null
            else if (!DriveState.ldwActive) Toast.makeText(this, "차선경고가 꺼져 있어 영상이 없어요", Toast.LENGTH_LONG).show()
        }
        settingsBtn = makeBtn(row2) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
        exitBtn = makeBtn(row2) {
            DriveService.stop(this)
            finish()
        }
        closeBtn = makeBtn(row1) { finish() }
        restyle()

        val root = FrameLayout(this)
        root.addView(hud, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val barLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        )
        barLp.setMargins(dp(16), 0, dp(16), dp(10))
        root.addView(bar, barLp)
        // 주행거리를 누르면 ODO/DAY/NOW, 시계를 누르면 12/24시간, 다른 곳을 누르면 버튼 표시
        hud.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) { touchX = e.x; touchY = e.y }
            false
        }
        hud.setOnClickListener {
            if (hud.isTripArea(touchX, touchY)) {
                hud.nextTripMode()
            } else if (hud.isClockArea(touchX, touchY)) {
                hud.toggleClock()
            } else if (hud.isUnitArea(touchX, touchY)) {
                hud.toggleUnit()
            } else {
                restyle()
                bar.visibility = View.VISIBLE
                scheduleHide()
            }
        }
        setContentView(root)
        startWithPermissions()
    }

    /** 블랙박스·차선경고 켜기/끄기: 바로 카메라에 반영 */
    private fun toggleOption(key: String, current: Boolean) {
        val on = !current
        Prefs.putBool(this, key, on)
        if (on && !DriveService.granted(this, Manifest.permission.CAMERA)) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 11)
            return
        }
        if (DriveService.running) DriveService.reload(this) else startService()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun makeBtn(row: LinearLayout, onClick: () -> Unit): TextView {
        val t = TextView(this)
        // 폰 글꼴 크기 설정과 상관없이 같은 크기 (잘림 방지)
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
        t.setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
        t.gravity = Gravity.CENTER
        t.setSingleLine(true)
        t.setPadding(dp(4), 0, dp(4), 0)
        t.isClickable = true
        t.setOnClickListener {
            onClick()
            restyle()
            scheduleHide()
        }
        val lp = LinearLayout.LayoutParams(0, dp(42), 1f)
        lp.setMargins(dp(4), 0, dp(4), 0)
        row.addView(t, lp)
        return t
    }

    private fun pill(fill: Int, stroke: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(fill)
        g.setCornerRadius(dp(20).toFloat())
        g.setStroke(dp(2), stroke)
        return g
    }

    /** 버튼 모양: 켜진 것은 HUD 색으로 꽉 채우고, 꺼진 것은 회색 테두리 */
    private fun restyle() {
        val main = HudView.PALETTE[Prefs.hudColor(this).coerceIn(0, HudView.PALETTE.size - 1)]
        val faint = (main and 0x00FFFFFF) or 0x2E000000
        val half = (main and 0x00FFFFFF) or 0x66000000
        val grayLine = Color.rgb(80, 80, 80)
        val grayText = Color.rgb(150, 150, 150)
        val red = Color.rgb(255, 80, 70)

        val bg = GradientDrawable()
        bg.setColor(0xEE101010.toInt())
        bg.setCornerRadius(dp(26).toFloat())
        bg.setStroke(dp(1), half)
        bar.background = bg

        fun toggle(t: TextView, label: String, on: Boolean) {
            t.text = label + if (on) "  ON" else "  OFF"
            if (on) { t.background = pill(main, main); t.setTextColor(Color.BLACK) }
            else { t.background = pill(Color.TRANSPARENT, grayLine); t.setTextColor(grayText) }
        }
        fun normal(t: TextView, label: String) {
            t.text = label
            t.background = pill(faint, main)
            t.setTextColor(main)
        }

        toggle(recBtn, "● 녹화", Prefs.recEnabled(this))
        toggle(ldwBtn, "▮▮ 차선", Prefs.ldwEnabled(this))
        normal(colorBtn, "◐ 색상: " + Prefs.HUD_COLORS[Prefs.hudColor(this).coerceIn(0, Prefs.HUD_COLORS.size - 1)])
        colorBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        recBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        ldwBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        normal(eventBtn, "⚑ 이벤트")
        if (DriveState.showPreview) { camBtn.text = "◉ 카메라"; camBtn.background = pill(main, main); camBtn.setTextColor(Color.BLACK) }
        else normal(camBtn, "◉ 카메라")
        normal(settingsBtn, "⚙ 설정")
        normal(closeBtn, "▾ HUD 숨기기")
        exitBtn.text = "■ 주행 종료"
        exitBtn.background = pill(Color.TRANSPARENT, red)
        exitBtn.setTextColor(red)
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
        val micWanted = Prefs.recAudio(this) || (Prefs.ldwEnabled(this) && Prefs.turnDetect(this))
        if (micWanted && !DriveService.granted(this, Manifest.permission.RECORD_AUDIO)) {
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
