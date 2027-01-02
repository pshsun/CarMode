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
        singleLine(canvas, line, w * 0.04f, h * 0.80f, w * 0.70f, u * 0.058f, if (dest == null && nav == null) gray else main, bold)
        // 남은 거리 · 도착 시간 (티맵 알림에 있을 때)
        // 접근성으로 읽은 티맵 값(폰·태블릿)을 먼저, 없으면 알림에서 찾은 값
        val info = NavInfo.text() ?: DriveState.navInfo?.takeIf { navAge < 30 * 60_000L }
        if (info != null) singleLine(canvas, "   $info", w * 0.04f, h * 0.865f, w * 0.70f, u * 0.048f, dim(main, 0.75f), mono)

        // ── 오른쪽 주행 패널: 원근 차선 + 내 차 + MAX·AVG
        drawLanePanel(canvas, w, h, u, now, warn, blink)

        // ── 카메라 보기 (차선 인식 확인용)
        box.set(w * 0.03f, h * 0.27f, w * 0.27f, h * 0.70f)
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

        // ── 알림 문구
        val note = DriveState.recError ?: DriveState.ldwNote
        if (note != null) text(canvas, note, w * 0.04f, h * 0.30f, u * 0.04f, red, bold, Paint.Align.LEFT)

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
     * 오른쪽 패널: 위로 갈수록 좁아지는 차선(달리는 속도에 맞춰 점선이 흘러감),
     * 아래에는 내 차(차선 안 위치를 따라 좌우로 움직임), 위에는 MAX·AVG.
     */
    private fun drawLanePanel(c: Canvas, w: Float, h: Float, u: Float, now: Long, warn: Boolean, blink: Boolean) {
        val lane = DriveState.lane
        val active = DriveState.ldwActive
        val top = h * 0.05f
        val bottom = h * 0.74f
        val cx = w * 0.87f
        val halfBottom = w * 0.092f   // 아래쪽 차선 반폭
        val halfTop = w * 0.045f      // 위쪽 차선 반폭

        fun laneX(side: Int, y: Float): Float {
            val t = (y - top) / (bottom - top)  // 0 위 ~ 1 아래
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

        // 도로 바닥 (아주 옅은 사다리꼴)
        p.style = Paint.Style.FILL
        p.color = Color.rgb(18, 18, 18)
        val road = android.graphics.Path()
        road.moveTo(laneX(-1, top), top); road.lineTo(laneX(1, top), top)
        road.lineTo(laneX(1, bottom), bottom); road.lineTo(laneX(-1, bottom), bottom); road.close()
        c.drawPath(road, p)

        // 흐르는 점선 차선
        val dash = (bottom - top) / 6f
        val speedPx = DriveState.speedKmh / 3.6f * (dash / 6f)  // 초당 이동 픽셀
        val phase = ((now / 1000f) * speedPx) % dash
        p.strokeCap = Paint.Cap.ROUND
        for (side in intArrayOf(-1, 1)) {
            p.color = if (side < 0) lc else rc
            var y = top - dash + phase
            while (y < bottom) {
                val y1 = maxOf(y, top)
                val y2 = minOf(y + dash * 0.55f, bottom)
                if (y2 > y1) {
                    val t1 = (y1 - top) / (bottom - top)
                    val t2 = (y2 - top) / (bottom - top)
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = u * (0.012f + 0.016f * (t1 + t2) / 2f)
                    c.drawLine(laneX(side, y1), y1, laneX(side, y2), y2, p)
                }
                y += dash
            }
        }
        p.strokeCap = Paint.Cap.BUTT

        // 깜빡이 소리 감지 중: 초록 화살표 깜빡임 (차선경고 잠시 멈춤)
        if (now < DriveState.turnSignalUntil) {
            text(c, "◀  ▶", cx, h * 0.055f, u * 0.05f, if (blink) Color.rgb(60, 230, 110) else ghost, bold, Paint.Align.CENTER)
        }

        // MAX · AVG
        val labelC = dim(main, 0.6f)
        text(c, "MAX", cx, h * 0.115f, u * 0.04f, labelC, bold, Paint.Align.CENTER)
        text(c, DriveState.maxKmh.roundToInt().toString(), cx, h * 0.215f, u * 0.095f, main, mono, Paint.Align.CENTER)
        text(c, "AVG", cx, h * 0.285f, u * 0.04f, labelC, bold, Paint.Align.CENTER)
        text(c, DriveState.avgKmh.roundToInt().toString(), cx, h * 0.385f, u * 0.095f, main, mono, Paint.Align.CENTER)

        // 내 차: 차선 안 위치(offset)만큼 좌우로
        val carY = h * 0.60f
        val laneHalf = laneX(1, carY) - cx
        val off = if (active) (DriveState.lane.offset ?: 0f).coerceIn(-0.6f, 0.6f) else 0f
        val carX = cx + off * laneHalf * 2f
        drawCar(c, carX, carY, laneHalf * 0.78f, h * 0.24f, if (warn) red else main)
    }

    /** 위에서 본 자동차 */
    private fun drawCar(c: Canvas, x: Float, y: Float, cw: Float, ch: Float, col: Int) {
        val l = x - cw / 2; val r = x + cw / 2
        val t = y - ch / 2; val b = y + ch / 2
        // 그림자
        p.style = Paint.Style.FILL
        p.color = Color.argb(120, 0, 0, 0)
        c.drawRoundRect(RectF(l - cw * 0.06f, t + ch * 0.04f, r + cw * 0.06f, b + ch * 0.04f), cw * 0.4f, cw * 0.4f, p)
        // 사이드미러
        p.color = col
        c.drawRoundRect(RectF(l - cw * 0.14f, t + ch * 0.30f, l + cw * 0.02f, t + ch * 0.37f), cw * 0.04f, cw * 0.04f, p)
        c.drawRoundRect(RectF(r - cw * 0.02f, t + ch * 0.30f, r + cw * 0.14f, t + ch * 0.37f), cw * 0.04f, cw * 0.04f, p)
        // 차체
        p.color = dim(col, 0.35f)
        c.drawRoundRect(RectF(l, t, r, b), cw * 0.38f, cw * 0.38f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = cw * 0.06f
        p.color = col
        c.drawRoundRect(RectF(l, t, r, b), cw * 0.38f, cw * 0.38f, p)
        // 앞유리 · 지붕 · 뒷유리
        p.style = Paint.Style.FILL
        p.color = Color.argb(230, Color.red(col), Color.green(col), Color.blue(col))
        c.drawRoundRect(RectF(l + cw * 0.14f, t + ch * 0.22f, r - cw * 0.14f, t + ch * 0.40f), cw * 0.12f, cw * 0.12f, p)
        p.color = dim(col, 0.55f)
        c.drawRoundRect(RectF(l + cw * 0.18f, t + ch * 0.43f, r - cw * 0.18f, t + ch * 0.70f), cw * 0.1f, cw * 0.1f, p)
        p.color = Color.argb(200, Color.red(col), Color.green(col), Color.blue(col))
        c.drawRoundRect(RectF(l + cw * 0.18f, t + ch * 0.73f, r - cw * 0.18f, t + ch * 0.84f), cw * 0.08f, cw * 0.08f, p)
        // 전조등 · 후미등
        p.color = Color.WHITE
        c.drawRoundRect(RectF(l + cw * 0.10f, t + ch * 0.03f, l + cw * 0.32f, t + ch * 0.08f), cw * 0.04f, cw * 0.04f, p)
        c.drawRoundRect(RectF(r - cw * 0.32f, t + ch * 0.03f, r - cw * 0.10f, t + ch * 0.08f), cw * 0.04f, cw * 0.04f, p)
        p.color = red
        c.drawRoundRect(RectF(l + cw * 0.10f, b - ch * 0.07f, l + cw * 0.30f, b - ch * 0.03f), cw * 0.03f, cw * 0.03f, p)
        c.drawRoundRect(RectF(r - cw * 0.30f, b - ch * 0.07f, r - cw * 0.10f, b - ch * 0.03f), cw * 0.03f, cw * 0.03f, p)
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
