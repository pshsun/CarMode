package com.carmode.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** HUD 화면 (가로 기준) */
class HudView(c: Context) : View(c) {

    companion object {
        /** Prefs.HUD_COLORS와 같은 순서: 앰버, 그린, 블루, 화이트, 레드 */
        val PALETTE = intArrayOf(
            Color.rgb(255, 176, 0),
            Color.rgb(60, 230, 110),
            Color.rgb(40, 170, 255),
            Color.rgb(235, 235, 235),
            Color.rgb(255, 70, 60),
        )
    }

    private val red = Color.rgb(255, 60, 40)
    private val green = Color.rgb(0, 175, 135)
    private val gray = Color.rgb(90, 90, 90)

    private var main = PALETTE[0]
    private var ghost = dim(PALETTE[0])

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mono: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val bold: Typeface = Typeface.DEFAULT_BOLD
    private val hmFmt = SimpleDateFormat("h:mm", Locale.US)
    private val hm24Fmt = SimpleDateFormat("HH:mm", Locale.US)
    private val ampmFmt = SimpleDateFormat("a", Locale.US)
    private val box = RectF()

    private var destKey = ""
    private var destName = ""

    private fun dim(col: Int) = Color.rgb(
        (Color.red(col) * 0.2f).toInt(), (Color.green(col) * 0.2f).toInt(), (Color.blue(col) * 0.2f).toInt()
    )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawColor(Color.BLACK)

        val ci = Prefs.hudColor(context).coerceIn(0, PALETTE.size - 1)
        main = PALETTE[ci]
        ghost = dim(main)

        val now = System.currentTimeMillis()
        val blink = (now / 300) % 2 == 0L
        val warn = now < DriveState.laneWarnUntil
        val u = minOf(h, w / 2f)

        // ── 시계 (12시간)
        val date = Date(now)
        val c24 = Prefs.bool(context, "clock_24", false)
        val hm = (if (c24) hm24Fmt else hmFmt).format(date)
        val cs = u * 0.14f
        text(canvas, hm, w * 0.04f, u * 0.17f, cs, main, mono, Paint.Align.LEFT)
        if (!c24) {
            p.textSize = cs; p.typeface = mono
            val hmW = p.measureText(hm)
            text(canvas, ampmFmt.format(date), w * 0.04f + hmW + u * 0.02f, u * 0.17f, u * 0.055f, main, bold, Paint.Align.LEFT)
        }

        // ── 주행거리: 누를 때마다 ODO → DAY → NOW
        val mode = Prefs.int(context, "trip_mode", 0).coerceIn(0, 2)
        val km = when (mode) { 0 -> DriveState.odoKm; 1 -> DriveState.dayKm; else -> DriveState.nowKm }
        val label = when (mode) { 0 -> "ODO"; 1 -> "DAY"; else -> "NOW" }
        val kmText = if (km >= 1000) String.format(Locale.US, "%.0f", km) else String.format(Locale.US, "%.1f", km)
        text(canvas, kmText, w * 0.66f, u * 0.16f, u * 0.10f, main, mono, Paint.Align.RIGHT)
        text(canvas, label, w * 0.67f, u * 0.11f, u * 0.05f, main, bold, Paint.Align.LEFT)
        text(canvas, "km", w * 0.67f, u * 0.17f, u * 0.045f, main, bold, Paint.Align.LEFT)

        // ── 속도
        val sx = w * 0.50f
        val sy = h * 0.64f
        val ss = u * 0.44f
        val spd = DriveState.speedKmh.roundToInt().coerceIn(0, 999)
        text(canvas, "888", sx, sy, ss, ghost, mono, Paint.Align.CENTER)
        text(canvas, String.format(Locale.US, "%3d", spd), sx, sy, ss, if (warn) red else main, mono, Paint.Align.CENTER)
        text(canvas, "km/h", w * 0.70f, h * 0.28f, u * 0.07f, main, bold, Paint.Align.RIGHT)

        // ── 목적지 한 줄 (속도 밑, 항상)
        val dest = destination()
        val navAge = now - DriveState.navTime
        val nav = DriveState.navText?.trim()?.takeIf { it.isNotEmpty() && navAge < 30 * 60_000L }
        // 티맵 안내 글자가 있으면 그것을, 없으면 폰에서 공유한 목적지를 보여줌
        val line = when {
            nav != null -> "▶ $nav"
            dest != null -> "▶ $dest"
            else -> "목적지 없음"
        }
        singleLine(canvas, line, w * 0.50f, h * 0.81f, w * 0.92f, u * 0.075f, if (dest == null && nav == null) gray else main)

        // ── MAX · AVG (이번 주행)
        ring(canvas, w * 0.87f, h * 0.23f, u * 0.12f, DriveState.maxKmh.roundToInt(), "MAX")
        ring(canvas, w * 0.87f, h * 0.52f, u * 0.12f, DriveState.avgKmh.roundToInt(), "AVG")

        // ── 카메라 보기 (차선 인식 확인용)
        box.set(w * 0.03f, h * 0.27f, w * 0.27f, h * 0.70f)
        val pv = DriveState.preview
        if (DriveState.showPreview && pv != null) drawPreview(canvas, pv)

        // ── 아래 상태줄
        val by = h * 0.94f
        val bs = u * 0.06f
        text(canvas, if (DriveState.gpsFix) "GPS:ON" else "GPS:--", w * 0.04f, by, bs, if (DriveState.gpsFix) main else gray, mono, Paint.Align.LEFT)

        if (DriveState.recording) {
            p.style = Paint.Style.FILL
            p.color = if (blink) red else dim(red)
            canvas.drawCircle(w * 0.21f, by - bs * 0.35f, bs * 0.3f, p)
            text(canvas, "REC", w * 0.23f, by, bs, red, mono, Paint.Align.LEFT)
        } else if (Prefs.recEnabled(context).not()) {
            text(canvas, "REC OFF", w * 0.20f, by, bs * 0.8f, gray, mono, Paint.Align.LEFT)
        }

        if (DriveState.ldwActive) {
            val lane = DriveState.lane
            val lc = when {
                warn && DriveState.laneWarnSide < 0 -> if (blink) red else ghost
                lane.left != null -> green
                else -> gray
            }
            val rc = when {
                warn && DriveState.laneWarnSide > 0 -> if (blink) red else ghost
                lane.right != null -> green
                else -> gray
            }
            text(canvas, "▌", w * 0.36f, by, bs * 1.2f, lc, bold, Paint.Align.CENTER)
            text(canvas, "LANE", w * 0.40f, by, bs * 0.8f, main, mono, Paint.Align.CENTER)
            text(canvas, "▐", w * 0.44f, by, bs * 1.2f, rc, bold, Paint.Align.CENTER)
        } else if (!Prefs.ldwEnabled(context)) {
            text(canvas, "LANE OFF", w * 0.40f, by, bs * 0.8f, gray, mono, Paint.Align.CENTER)
        }

        if (DriveState.batteryPct >= 0) {
            val bt = (if (DriveState.charging) "+" else "") + "${DriveState.batteryPct}%  " +
                String.format(Locale.US, "%.0f°C", DriveState.tempC)
            text(canvas, bt, w * 0.62f, by, bs, if (DriveState.tempC >= 45f) red else main, mono, Paint.Align.CENTER)
        }

        // ── 알림 문구
        val note = DriveState.recError ?: DriveState.ldwNote
        if (note != null) text(canvas, note, w * 0.04f, h * 0.875f, u * 0.042f, red, bold, Paint.Align.LEFT)

        if (now < DriveState.eventUntil) {
            text(canvas, "이벤트 영상 보관", w * 0.5f, h * 0.27f, u * 0.08f, red, bold, Paint.Align.CENTER)
        }

        if (warn) {
            if (blink) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = u * 0.03f
                p.color = red
                canvas.drawRect(u * 0.015f, u * 0.015f, w - u * 0.015f, h - u * 0.015f, p)
            }
            val msg = if (DriveState.laneWarnSide < 0) "◀ 차선 이탈" else "차선 이탈 ▶"
            text(canvas, msg, w * 0.5f, h * 0.27f, u * 0.10f, red, bold, Paint.Align.CENTER)
        }
    }

    /** 시계 부분(왼쪽 위)을 눌렀는지 */
    fun isClockArea(x: Float, y: Float) = x < width * 0.36f && y < height * 0.24f

    /** 12시간 ↔ 24시간 */
    fun toggleClock() {
        Prefs.putBool(context, "clock_24", !Prefs.bool(context, "clock_24", false))
        invalidate()
    }

    /** 주행거리 표시 부분(오른쪽 위)을 눌렀는지 */
    fun isTripArea(x: Float, y: Float) =
        x > width * 0.40f && x < width * 0.80f && y < height * 0.24f

    /** ODO → DAY → NOW 순서로 바꿈 */
    fun nextTripMode() {
        Prefs.putInt(context, "trip_mode", (Prefs.int(context, "trip_mode", 0) + 1) % 3)
        invalidate()
    }

    /** 폰이 보낸(또는 태블릿이 받은) 가장 최근 목적지 이름. 12시간 지나면 표시 안 함 */
    private fun destination(): String? {
        val sp = Prefs.sp(context)
        val pid = sp.getLong("pending_id", 0)
        val lid = sp.getLong("last_dest_id", 0)
        val id: Long
        val txt: String
        if (pid >= lid) {
            id = pid; txt = sp.getString("pending_text", "") ?: ""
        } else {
            id = lid; txt = sp.getString("last_dest_text", "") ?: ""
        }
        if (id == 0L || txt.isEmpty() || System.currentTimeMillis() - id > 12 * 3600_000L) return null
        if (txt != destKey) {
            destKey = txt
            destName = Relay.parse(txt).name
        }
        return destName
    }

    private fun text(
        c: Canvas, s: String, x: Float, y: Float, size: Float,
        color: Int, tf: Typeface, align: Paint.Align,
    ) {
        p.style = Paint.Style.FILL
        p.color = color
        p.textSize = size
        p.typeface = tf
        p.textAlign = align
        c.drawText(s, x, y, p)
    }

    /** 한 줄로, 넘치면 … 으로 자름 */
    private fun singleLine(c: Canvas, s: String, cx: Float, y: Float, maxW: Float, size: Float, color: Int) {
        p.textSize = size
        p.typeface = bold
        var out = s
        val n = p.breakText(s, true, maxW, null)
        if (n < s.length) out = s.substring(0, (n - 1).coerceAtLeast(1)) + "…"
        text(c, out, cx, y, size, color, bold, Paint.Align.CENTER)
    }

    private fun ring(c: Canvas, cx: Float, cy: Float, r: Float, value: Int, label: String) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = r * 0.07f
        p.color = main
        c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), 135f, 270f, false, p)
        text(c, value.toString(), cx, cy + r * 0.2f, r * 0.62f, main, mono, Paint.Align.CENTER)
        text(c, label, cx, cy + r * 0.95f, r * 0.32f, main, bold, Paint.Align.CENTER)
    }

    /** 카메라 보기: 흑백 영상 + 찾은 차선(초록) + 중앙선(노랑) */
    private fun drawPreview(c: Canvas, bmp: Bitmap) {
        val lane = DriveState.lane
        c.drawBitmap(bmp, null, box, null)
        val sx = box.width() / lane.w.coerceAtLeast(1)
        val sy = box.height() / lane.h.coerceAtLeast(1)
        fun gx(x: Float) = box.left + x * sx
        fun gy(y: Float) = box.top + y * sy

        p.style = Paint.Style.STROKE
        p.strokeWidth = box.width() * 0.012f
        p.color = Color.argb(150, 255, 176, 0)
        c.drawLine(box.left, gy(lane.roiTop.toFloat()), box.right, gy(lane.roiTop.toFloat()), p)
        p.color = Color.YELLOW
        val cx = lane.centerX * lane.w
        c.drawLine(gx(cx), gy(lane.roiTop.toFloat()), gx(cx), gy(lane.roiBottom.toFloat()), p)

        p.strokeWidth = box.width() * 0.02f
        for (line in listOf(lane.left, lane.right)) {
            if (line == null) continue
            p.color = green
            val y1 = lane.roiTop.toFloat()
            val y2 = lane.roiBottom.toFloat()
            c.drawLine(gx(line.x(y1)), gy(y1), gx(line.x(y2)), gy(y2), p)
        }
        p.strokeWidth = 2f
        p.color = main
        c.drawRect(box, p)
    }
}
