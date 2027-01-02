package com.carmode.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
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
        /** 차 그림 세로÷가로 */
        const val CAR_RATIO = 1.9f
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
    /** 누르면 바뀌는 자리 (테두리를 그리고, 누른 곳 판단에도 씀) */
    private val clockR = RectF()
    private val tripR = RectF()
    private val unitR = RectF()
    private val mile get() = Prefs.bool(context, "unit_mile", false)
    private fun conv(kmOrKmh: Double) = if (mile) kmOrKmh * 0.621371 else kmOrKmh

    private var destKey = ""
    private var destName = ""

    private fun dim(col: Int, f: Float = 0.2f) = Color.rgb(
        (Color.red(col) * f).toInt(), (Color.green(col) * f).toInt(), (Color.blue(col) * f).toInt()
    )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawColor(Color.BLACK)

        val ci = Prefs.hudColor(context).coerceIn(0, PALETTE.size - 1)
        main = PALETTE[ci]
        ghost = dim(main, 0.09f)  // 꺼진 자리 888은 아주 희미하게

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
        p.textSize = cs; p.typeface = mono
        var clockW = p.measureText(hm)
        if (!c24) {
            val ap = ampmFmt.format(date)
            text(canvas, ap, w * 0.04f + clockW + u * 0.02f, u * 0.17f, u * 0.055f, main, bold, Paint.Align.LEFT)
            p.textSize = u * 0.055f; p.typeface = bold
            clockW += u * 0.02f + p.measureText(ap)
        }
        clockR.set(w * 0.04f - u * 0.03f, u * 0.035f, w * 0.04f + clockW + u * 0.03f, u * 0.205f)
        tapFrame(canvas, clockR, u)

        // ── 속도
        val sx = w * 0.45f
        val sy = h * 0.64f
        val ss = u * 0.44f
        val spd = conv(DriveState.speedKmh.toDouble()).roundToInt().coerceIn(0, 999)
        val lim = DriveState.limitKmh
        val over = lim > 0 && DriveState.speedKmh > lim
        // 숫자마다 '8' 너비의 칸을 잡아 꺼진 888과 정확히 겹치게
        p.textSize = ss; p.typeface = mono
        val cell = p.measureText("8")
        val digits = spd.toString().padStart(3, ' ')
        for (i in 0 until 3) {
            val cx = sx + (i - 1) * cell
            text(canvas, "8", cx, sy, ss, ghost, mono, Paint.Align.CENTER)
            val ch = digits[i]
            if (ch != ' ') text(canvas, ch.toString(), cx, sy, ss, if (warn || over) red else main, mono, Paint.Align.CENTER)
        }

        // ── 제한속도 표지판 + 단속카메라 거리 (위 가운데)
        if (lim > 0) {
            val cx = w * 0.41f
            val cy = h * 0.15f
            val r = u * 0.105f
            p.style = Paint.Style.FILL
            p.color = Color.WHITE
            canvas.drawCircle(cx, cy, r, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = r * 0.2f
            p.color = red
            canvas.drawCircle(cx, cy, r * 0.9f, p)
            val ls = if (lim >= 100) r * 0.78f else r * 0.95f
            text(canvas, lim.toString(), cx, cy + ls * 0.36f, ls, Color.BLACK, bold, Paint.Align.CENTER)
            val cd = DriveState.camDistM
            if (cd >= 0) {
                val near = cd <= 350
                text(canvas, "단속", cx + r + u * 0.03f, cy - u * 0.005f, u * 0.045f, if (near && blink) red else main, bold, Paint.Align.LEFT)
                text(canvas, "${cd}m", cx + r + u * 0.03f, cy + u * 0.055f, u * 0.06f, if (near) red else main, mono, Paint.Align.LEFT)
            }
        }
        val unit = if (mile) "mph" else "km/h"
        val us = u * 0.062f
        text(canvas, unit, w * 0.645f, h * 0.28f, us, main, bold, Paint.Align.RIGHT)
        p.textSize = us; p.typeface = bold
        val uw = p.measureText(unit)
        unitR.set(w * 0.645f - uw - u * 0.03f, h * 0.28f - us - u * 0.02f, w * 0.645f + u * 0.03f, h * 0.28f + u * 0.03f)
        tapFrame(canvas, unitR, u)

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
        singleLine(canvas, line, w * 0.04f, h * 0.745f, w * 0.60f, u * 0.062f, if (dest == null && nav == null) gray else main, bold)
        // 남은 거리 · 도착 시간 (티맵 알림에 있을 때)
        // 접근성으로 읽은 티맵 값(폰·태블릿)을 먼저, 없으면 알림에서 찾은 값
        val info = NavInfo.text() ?: DriveState.navInfo?.takeIf { navAge < 30 * 60_000L }
        if (info != null) singleLine(canvas, "   $info", w * 0.04f, h * 0.825f, w * 0.60f, u * 0.046f, dim(main, 0.75f), mono)

        // ── 오른쪽 주행 패널: 원근 차선 + 내 차 + MAX·AVG
        drawLanePanel(canvas, w, h, u, now, warn, blink)

        // ── 카메라 보기 (차선 인식 확인용)
        box.set(w * 0.03f, h * 0.25f, w * 0.25f, h * 0.64f)
        val pv = DriveState.preview
        if (DriveState.showPreview && pv != null) drawPreview(canvas, pv)

        // ── 아래 상태줄: ● GPS   ● REC   ▭ 38%   36°
        val by = h * 0.955f
        val bs = u * 0.045f
        val labelC = dim(main, 0.65f)
        var x = w * 0.04f
        fun dot(col: Int) {
            p.style = Paint.Style.FILL
            p.color = col
            canvas.drawCircle(x + bs * 0.3f, by - bs * 0.36f, bs * 0.3f, p)
            x += bs * 0.9f
        }
        fun word(s: String, col: Int) {
            text(canvas, s, x, by, bs, col, bold, Paint.Align.LEFT)
            p.textSize = bs; p.typeface = bold
            x += p.measureText(s) + bs * 1.6f
        }
        dot(if (DriveState.gpsFix) Color.rgb(61, 220, 132) else gray)
        word("GPS", if (DriveState.gpsFix) labelC else gray)
        when {
            DriveState.recording -> { dot(if (blink) red else dim(red, 0.35f)); word("REC", red) }
            !Prefs.recEnabled(context) -> { dot(gray); word("REC OFF", gray) }
        }
        if (DriveState.batteryPct >= 0) {
            // 배터리 모양
            val bw = bs * 1.7f; val bh = bs * 0.85f
            val top = by - bs * 0.8f
            p.style = Paint.Style.STROKE
            p.strokeWidth = bs * 0.1f
            p.color = labelC
            canvas.drawRoundRect(RectF(x, top, x + bw, top + bh), bs * 0.15f, bs * 0.15f, p)
            p.style = Paint.Style.FILL
            canvas.drawRect(x + bw, top + bh * 0.3f, x + bw + bs * 0.12f, top + bh * 0.7f, p)
            val lv = DriveState.batteryPct.coerceIn(0, 100) / 100f
            p.color = when {
                DriveState.charging -> Color.rgb(61, 220, 132)
                lv < 0.2f -> red
                else -> main
            }
            canvas.drawRoundRect(RectF(x + bs * 0.12f, top + bs * 0.12f, x + bs * 0.12f + (bw - bs * 0.24f) * lv, top + bh - bs * 0.12f), bs * 0.08f, bs * 0.08f, p)
            x += bw + bs * 0.5f
            word("${DriveState.batteryPct}%", labelC)
            val hot = DriveState.tempC >= 45f
            word(String.format(Locale.US, "%.0f°", DriveState.tempC), if (hot) red else labelC)
        }

        // ── 주행거리 (아래 가운데): 누를 때마다 ODO → DAY → NOW
        val mode = Prefs.int(context, "trip_mode", 0).coerceIn(0, 2)
        val km = conv(when (mode) { 0 -> DriveState.odoKm; 1 -> DriveState.dayKm; else -> DriveState.nowKm })
        val label = when (mode) { 0 -> "ODO"; 1 -> "DAY"; else -> "NOW" }
        val kmText = if (km >= 1000) String.format(Locale.US, "%.0f", km) else String.format(Locale.US, "%.1f", km)
        val tx = w * 0.60f
        val tsz = u * 0.068f
        text(canvas, kmText, tx, by, tsz, main, mono, Paint.Align.RIGHT)
        text(canvas, label, tx + u * 0.012f, by - tsz * 0.52f, u * 0.036f, labelC, bold, Paint.Align.LEFT)
        text(canvas, if (mile) "mi" else "km", tx + u * 0.012f, by, u * 0.036f, labelC, bold, Paint.Align.LEFT)
        p.textSize = tsz; p.typeface = mono
        val kw = p.measureText(kmText)
        tripR.set(tx - kw - u * 0.03f, by - tsz - u * 0.02f, tx + u * 0.09f, by + u * 0.025f)
        tapFrame(canvas, tripR, u)

        // ── 알림 문구
        val note = DriveState.recError ?: DriveState.ldwNote
        if (note != null) text(canvas, note, w * 0.04f, h * 0.30f, u * 0.04f, red, bold, Paint.Align.LEFT)

        if (now < DriveState.eventUntil) {
            text(canvas, "이벤트 영상 보관", w * 0.5f, h * 0.27f, u * 0.08f, red, bold, Paint.Align.CENTER)
        }

        if (now < DriveState.fcwUntil) {
            if (blink) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = u * 0.03f
                p.color = red
                canvas.drawRect(u * 0.015f, u * 0.015f, w - u * 0.015f, h - u * 0.015f, p)
            }
            text(canvas, "▲ 앞차 주의", w * 0.30f, h * 0.27f, u * 0.10f, red, bold, Paint.Align.CENTER)
        } else if (warn) {
            if (blink) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = u * 0.03f
                p.color = red
                canvas.drawRect(u * 0.015f, u * 0.015f, w - u * 0.015f, h - u * 0.015f, p)
            }
            val msg = if (DriveState.laneWarnSide < 0) "◀ 차선 이탈" else "차선 이탈 ▶"
            text(canvas, msg, w * 0.30f, h * 0.27f, u * 0.10f, red, bold, Paint.Align.CENTER)
        }
    }

    /** 시계 부분(왼쪽 위)을 눌렀는지 */
    fun isClockArea(x: Float, y: Float) = grown(clockR).contains(x, y)

    /** 단위(km/h ↔ mph) 부분 */
    fun isUnitArea(x: Float, y: Float) = grown(unitR).contains(x, y)

    fun toggleUnit() {
        Prefs.putBool(context, "unit_mile", !mile)
        invalidate()
    }

    /** 손가락으로 누르기 쉽게 조금 넓혀서 판단 */
    private fun grown(r: RectF): RectF {
        val m = height * 0.04f
        return RectF(r.left - m, r.top - m, r.right + m, r.bottom + m)
    }

    /** 누를 수 있는 자리: 아주 옅은 둥근 테두리 */
    private fun tapFrame(c: Canvas, r: RectF, u: Float) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = u * 0.004f
        p.color = dim(main, 0.32f)
        c.drawRoundRect(r, u * 0.03f, u * 0.03f, p)
        p.style = Paint.Style.FILL
    }

    /** 12시간 ↔ 24시간 */
    fun toggleClock() {
        Prefs.putBool(context, "clock_24", !Prefs.bool(context, "clock_24", false))
        invalidate()
    }

    /** 주행거리 표시 부분(오른쪽 위)을 눌렀는지 */
    fun isTripArea(x: Float, y: Float) = grown(tripR).contains(x, y)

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

    /** 한 줄로(왼쪽부터), 넘치면 … 으로 자름 */
    private fun singleLine(c: Canvas, s: String, x: Float, y: Float, maxW: Float, size: Float, color: Int, tf: Typeface) {
        p.textSize = size
        p.typeface = tf
        var out = s
        val n = p.breakText(s, true, maxW, null)
        if (n < s.length) out = s.substring(0, (n - 1).coerceAtLeast(1)) + "…"
        text(c, out, x, y, size, color, tf, Paint.Align.LEFT)
    }

    /**
     * 오른쪽 패널: 3차로 도로(가운데가 내 차로). 점선이 속도에 맞춰 흘러가고,
     * 아래에 내 차(차로 안 위치를 따라 좌우로), 앞에 인식한 차들, 맨 아래 MAX·AVG 글자.
     */
    private fun drawLanePanel(c: Canvas, w: Float, h: Float, u: Float, now: Long, warn: Boolean, blink: Boolean) {
        val active = DriveState.ldwActive
        val lane = DriveState.lane
        val top = h * 0.06f
        val bottom = h * 0.80f
        val cx = w * 0.82f
        val halfBottom = w * 0.05f    // 아래쪽 차로 반폭
        val halfTop = w * 0.017f      // 위쪽 차로 반폭

        /** side: ±1 내 차로 선, ±3 옆 차로 바깥 선 */
        fun laneX(side: Int, y: Float): Float {
            val t = ((y - top) / (bottom - top)).coerceIn(0f, 1f)
            return cx + side * (halfTop + (halfBottom - halfTop) * t)
        }

        val lc = when {
            !active -> ghost
            warn && DriveState.laneWarnSide < 0 -> if (blink) red else ghost
            lane.left != null -> main
            else -> gray
        }
        val rc = when {
            !active -> ghost
            warn && DriveState.laneWarnSide > 0 -> if (blink) red else ghost
            lane.right != null -> main
            else -> gray
        }
        val outer = dim(gray, 0.55f)

        // 도로 바닥: 3차로 전체는 아주 옅게, 내 차로는 조금 밝게
        p.style = Paint.Style.FILL
        fun trap(side: Int, col: Int) {
            p.color = col
            val path = android.graphics.Path()
            path.moveTo(laneX(-side, top), top); path.lineTo(laneX(side, top), top)
            path.lineTo(laneX(side, bottom), bottom); path.lineTo(laneX(-side, bottom), bottom); path.close()
            c.drawPath(path, p)
        }
        trap(3, Color.rgb(12, 12, 12))
        trap(1, Color.rgb(22, 22, 22))

        // 흐르는 점선
        val dash = (bottom - top) / 6f
        val speedPx = DriveState.speedKmh / 3.6f * (dash / 6f)  // 초당 이동 픽셀
        val phase = ((now / 1000f) * speedPx) % dash
        p.strokeCap = Paint.Cap.ROUND
        for (side in intArrayOf(-3, -1, 1, 3)) {
            p.color = when (side) { -1 -> lc; 1 -> rc; else -> outer }
            val thin = if (side == -3 || side == 3) 0.6f else 1f
            var y = top - dash + phase
            while (y < bottom) {
                val y1 = maxOf(y, top)
                val y2 = minOf(y + dash * 0.55f, bottom)
                if (y2 > y1) {
                    val t1 = (y1 - top) / (bottom - top)
                    val t2 = (y2 - top) / (bottom - top)
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = u * (0.008f + 0.012f * (t1 + t2) / 2f) * thin
                    c.drawLine(laneX(side, y1), y1, laneX(side, y2), y2, p)
                }
                y += dash
            }
        }
        p.strokeCap = Paint.Cap.BUTT

        // 깜빡이 소리 감지 중: 초록 화살표 깜빡임 (차선경고 잠시 멈춤)
        if (now < DriveState.turnSignalUntil) {
            text(c, "◀  ▶", cx, h * 0.05f, u * 0.05f, if (blink) Color.rgb(60, 230, 110) else ghost, bold, Paint.Align.CENTER)
        }

        // 내 차 크기·위치 (차로 폭의 약 60%)
        val cw = halfBottom * 1.2f
        val ch = cw * CAR_RATIO
        val carY = bottom - ch / 2f - h * 0.01f
        val laneHalf = laneX(1, carY) - cx

        // 앞차들
        if (active) drawVehicles(c, w, h, u, top, carY - ch / 2f, cx, ::laneX)

        // 내 차: 차로 안 위치(offset)만큼 좌우로
        val off = if (active) (lane.offset ?: 0f).coerceIn(-0.6f, 0.6f) else 0f
        val carX = cx + off * laneHalf * 2f
        drawCar(c, carX, carY, cw, ch, if (warn) red else main)

        // MAX · AVG 동그라미 두 개
        val rr = h * 0.062f
        val by2 = h * 0.895f
        val mx = conv(DriveState.maxKmh.toDouble()).roundToInt().toString()
        val av = conv(DriveState.avgKmh.toDouble()).roundToInt().toString()
        badge(c, cx - rr * 1.25f, by2, rr, "MAX", mx)
        badge(c, cx + rr * 1.25f, by2, rr, "AVG", av)
    }

    private fun badge(c: Canvas, x: Float, y: Float, r: Float, label: String, value: String) {
        p.style = Paint.Style.FILL
        p.color = Color.rgb(18, 18, 18)
        c.drawCircle(x, y, r, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = r * 0.06f
        p.color = dim(main, 0.55f)
        c.drawCircle(x, y, r, p)
        p.style = Paint.Style.FILL
        text(c, label, x, y - r * 0.28f, r * 0.34f, dim(main, 0.65f), bold, Paint.Align.CENTER)
        text(c, value, x, y + r * 0.50f, if (value.length >= 3) r * 0.62f else r * 0.74f, main, mono, Paint.Align.CENTER)
    }

    /**
     * 앞차: 멀수록 위로, 작게. 옆 차로 차는 흐리게.
     * 내 차로에서 가까우면(1초 안에 닿는 거리) 빨간색으로 바뀌고 거리(m)를 옆에 씀.
     */
    private fun drawVehicles(
        c: Canvas, w: Float, h: Float, u: Float,
        top: Float, myTop: Float, cx: Float,
        laneX: (Int, Float) -> Float,
    ) {
        val fresh = DriveState.demoCars || System.currentTimeMillis() - DriveState.vehiclesTime < 800
        if (!fresh) return
        val list = DriveState.vehicles
        if (list.isEmpty()) return
        val gapLimit = maxOf(8f, DriveState.speedKmh / 3.6f * 1.0f)  // 1초 거리, 최소 8m
        val nearest = list.filter { it.lane == 0 }.minByOrNull { it.distM }
        // 먼 차부터 그려서 가까운 차가 위에 오게
        for (v in list.sortedByDescending { it.distM }) {
            val k = v.distM / (v.distM + 30f)              // 0 가까움 ~ 1 멂
            val near = myTop - h * 0.015f
            val half = laneX(1, near - (near - top) * k) - cx
            // 멀수록 도로보다 더 빨리 작아지게 (원근감)
            val cw = half * 1.2f * (1f - 0.55f * k) * (VehicleGeom.widthM(v.kind) / 1.8f).coerceIn(0.55f, 1.3f)
            val ch = cw * CAR_RATIO * (if (v.kind == "truck" || v.kind == "bus") 1.4f else 1f)
            val yb = maxOf(near - (near - top) * k, top + ch)
            val inLane = (v.lateralM - v.lane * VehicleGeom.LANE_W) / VehicleGeom.LANE_W  // 차로 안 위치 -0.5~0.5
            var x = cx + (v.lane + inLane * 0.6f) * half * 2f
            x = x.coerceIn(laneX(-3, yb) + cw / 2f, maxOf(laneX(-3, yb) + cw / 2f, laneX(3, yb) - cw / 2f))
            val close = v.lane == 0 && (v.distM < gapLimit || (v === nearest && System.currentTimeMillis() < DriveState.fcwUntil))
            val col = when {
                close -> red
                v.lane == 0 -> main
                else -> dim(main, 0.45f)
            }
            drawCar(c, x, yb - ch / 2f, cw, ch, col)
            if (v === nearest) {
                text(c, "${v.distM.roundToInt()}m", x, yb + u * 0.04f, u * 0.035f, col, bold, Paint.Align.CENTER)
            }
        }
    }

    /** 위에서 본 차 (살짝 입체: 차체 좌우 음영, 유리 반사, 그림자) */
    private fun drawCar(c: Canvas, x: Float, y: Float, cw: Float, ch: Float, col: Int) {
        val l = x - cw / 2; val r = x + cw / 2
        val t = y - ch / 2; val b = y + ch / 2
        val rad = cw * 0.36f
        // 그림자 (오른쪽 아래로 살짝)
        p.style = Paint.Style.FILL
        p.color = Color.argb(150, 0, 0, 0)
        c.drawRoundRect(RectF(l + cw * 0.05f, t + ch * 0.05f, r + cw * 0.10f, b + ch * 0.04f), rad, rad, p)
        // 사이드미러
        p.color = dim(col, 0.8f)
        c.drawRoundRect(RectF(l - cw * 0.15f, t + ch * 0.29f, l + cw * 0.02f, t + ch * 0.36f), cw * 0.04f, cw * 0.04f, p)
        c.drawRoundRect(RectF(r - cw * 0.02f, t + ch * 0.29f, r + cw * 0.15f, t + ch * 0.36f), cw * 0.04f, cw * 0.04f, p)
        // 바퀴 (차체 밖으로 살짝)
        p.color = Color.rgb(25, 25, 25)
        for (wy in floatArrayOf(0.17f, 0.74f)) {
            c.drawRoundRect(RectF(l - cw * 0.05f, t + ch * wy, l + cw * 0.08f, t + ch * (wy + 0.13f)), cw * 0.04f, cw * 0.04f, p)
            c.drawRoundRect(RectF(r - cw * 0.08f, t + ch * wy, r + cw * 0.05f, t + ch * (wy + 0.13f)), cw * 0.04f, cw * 0.04f, p)
        }
        // 차체: 가운데가 밝고 양옆이 어두운 둥근 면
        val body = RectF(l, t, r, b)
        p.shader = LinearGradient(l, 0f, r, 0f,
            intArrayOf(dim(col, 0.30f), dim(col, 0.75f), dim(col, 0.95f), dim(col, 0.55f), dim(col, 0.22f)),
            floatArrayOf(0f, 0.3f, 0.5f, 0.72f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(body, rad, rad, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = cw * 0.045f
        p.color = col
        c.drawRoundRect(body, rad, rad, p)
        p.style = Paint.Style.FILL
        // 보닛 가운데 주름선
        p.color = Color.argb(70, 255, 255, 255)
        c.drawRect(x - cw * 0.015f, t + ch * 0.06f, x + cw * 0.015f, t + ch * 0.2f, p)
        // 앞유리 (위가 밝은 유리)
        p.shader = LinearGradient(0f, t + ch * 0.22f, 0f, t + ch * 0.40f,
            Color.rgb(70, 80, 95), Color.rgb(15, 18, 24), Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(l + cw * 0.13f, t + ch * 0.22f, r - cw * 0.13f, t + ch * 0.40f), cw * 0.12f, cw * 0.12f, p)
        // 지붕
        p.shader = LinearGradient(l, 0f, r, 0f,
            intArrayOf(dim(col, 0.45f), dim(col, 0.85f), dim(col, 0.40f)), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(l + cw * 0.17f, t + ch * 0.42f, r - cw * 0.17f, t + ch * 0.70f), cw * 0.1f, cw * 0.1f, p)
        // 뒷유리
        p.shader = LinearGradient(0f, t + ch * 0.72f, 0f, t + ch * 0.85f,
            Color.rgb(15, 18, 24), Color.rgb(55, 62, 75), Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(l + cw * 0.17f, t + ch * 0.72f, r - cw * 0.17f, t + ch * 0.85f), cw * 0.08f, cw * 0.08f, p)
        p.shader = null
        // 유리 반사 한 줄
        p.color = Color.argb(90, 255, 255, 255)
        c.drawRoundRect(RectF(l + cw * 0.22f, t + ch * 0.24f, l + cw * 0.34f, t + ch * 0.37f), cw * 0.04f, cw * 0.04f, p)
        // 전조등 · 후미등
        p.color = Color.WHITE
        c.drawRoundRect(RectF(l + cw * 0.10f, t + ch * 0.025f, l + cw * 0.32f, t + ch * 0.07f), cw * 0.04f, cw * 0.04f, p)
        c.drawRoundRect(RectF(r - cw * 0.32f, t + ch * 0.025f, r - cw * 0.10f, t + ch * 0.07f), cw * 0.04f, cw * 0.04f, p)
        p.color = red
        c.drawRoundRect(RectF(l + cw * 0.08f, b - ch * 0.055f, l + cw * 0.30f, b - ch * 0.02f), cw * 0.04f, cw * 0.04f, p)
        c.drawRoundRect(RectF(r - cw * 0.30f, b - ch * 0.055f, r - cw * 0.08f, b - ch * 0.02f), cw * 0.04f, cw * 0.04f, p)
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

        // 인식한 앞차 상자
        if (DriveState.demoCars || System.currentTimeMillis() - DriveState.vehiclesTime < 800) {
            p.strokeWidth = box.width() * 0.01f
            for (v in DriveState.vehicles) {
                p.color = if (v.lane == 0) Color.rgb(255, 90, 80) else Color.rgb(80, 200, 255)
                c.drawRect(box.left + v.l * box.width(), box.top + v.t * box.height(),
                    box.left + v.r * box.width(), box.top + v.b * box.height(), p)
            }
        }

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
