package com.carmode.app

import android.content.Context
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

/** HUD 화면. 가로 화면 기준으로 그리며, 좌우 반전은 DriveActivity가 scaleX로 처리합니다. */
class HudView(c: Context) : View(c) {

    private val amber = Color.rgb(255, 176, 0)
    private val ghost = Color.rgb(55, 36, 0)
    private val red = Color.rgb(255, 60, 40)
    private val green = Color.rgb(0, 175, 135)
    private val white = Color.WHITE
    private val gray = Color.rgb(90, 90, 90)

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mono: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val bold: Typeface = Typeface.DEFAULT_BOLD
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.KOREA)
    private val box = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawColor(Color.BLACK)

        val now = System.currentTimeMillis()
        val blink = (now / 300) % 2 == 0L
        val warn = now < DriveState.laneWarnUntil
        val u = minOf(h, w / 2f)  // 기준 크기

        // ── 위쪽: 시계 · 주행거리
        text(canvas, timeFmt.format(Date(now)), w * 0.04f, u * 0.15f, u * 0.11f, amber, mono, Paint.Align.LEFT)
        text(canvas, String.format(Locale.US, "%.1f", DriveState.tripKm), w * 0.66f, u * 0.15f, u * 0.10f, amber, mono, Paint.Align.RIGHT)
        text(canvas, "TRIP km", w * 0.67f, u * 0.15f, u * 0.045f, amber, bold, Paint.Align.LEFT)

        // ── 가운데: 속도 (꺼진 자리 888 + 실제 숫자)
        val sx = w * 0.52f
        val sy = h * 0.70f
        val ss = u * 0.46f
        val spd = DriveState.speedKmh.roundToInt().coerceIn(0, 999)
        text(canvas, "888", sx, sy, ss, ghost, mono, Paint.Align.CENTER)
        text(canvas, String.format(Locale.US, "%3d", spd), sx, sy, ss, if (warn) red else amber, mono, Paint.Align.CENTER)
        text(canvas, "km/h", w * 0.72f, h * 0.30f, u * 0.07f, amber, bold, Paint.Align.RIGHT)

        // ── 오른쪽: MAX · AVG
        ring(canvas, w * 0.87f, h * 0.30f, u * 0.13f, DriveState.maxKmh.roundToInt(), "MAX")
        ring(canvas, w * 0.87f, h * 0.66f, u * 0.13f, DriveState.avgKmh.roundToInt(), "AVG")

        // ── 왼쪽 상자: 카메라 보기 또는 내비 안내
        box.set(w * 0.04f, h * 0.28f, w * 0.29f, h * 0.74f)
        val pv = DriveState.preview
        if (DriveState.showPreview && pv != null) {
            drawPreview(canvas, pv)
        } else {
            val nav = DriveState.navText
            if (nav != null && now - DriveState.navTime < 60_000) {
                p.style = Paint.Style.FILL
                p.color = green
                canvas.drawRoundRect(box, u * 0.02f, u * 0.02f, p)
                drawWrapped(canvas, nav, box, u * 0.065f, white)
            }
        }

        // ── 아래쪽 상태줄
        val by = h * 0.93f
        val bs = u * 0.06f
        text(canvas, if (DriveState.gpsFix) "GPS:ON" else "GPS:--", w * 0.04f, by, bs, if (DriveState.gpsFix) amber else gray, mono, Paint.Align.LEFT)

        if (DriveState.recording) {
            p.style = Paint.Style.FILL
            p.color = if (blink) red else ghost
            canvas.drawCircle(w * 0.21f, by - bs * 0.35f, bs * 0.3f, p)
            text(canvas, "REC", w * 0.23f, by, bs, red, mono, Paint.Align.LEFT)
        }

        // 차선 표시 ◀ ▶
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
            text(canvas, "▌", w * 0.34f, by, bs * 1.2f, lc, bold, Paint.Align.CENTER)
            text(canvas, "LANE", w * 0.38f, by, bs * 0.8f, amber, mono, Paint.Align.CENTER)
            text(canvas, "▐", w * 0.42f, by, bs * 1.2f, rc, bold, Paint.Align.CENTER)
        }

        // 배터리 · 온도
        if (DriveState.batteryPct >= 0) {
            val bt = (if (DriveState.charging) "+" else "") + "${DriveState.batteryPct}%  " +
                String.format(Locale.US, "%.0f°C", DriveState.tempC)
            val hot = DriveState.tempC >= 45f
            text(canvas, bt, w * 0.60f, by, bs, if (hot) red else amber, mono, Paint.Align.CENTER)
        }

        // ── 알림 문구
        val note = DriveState.recError ?: DriveState.ldwNote
        if (note != null) text(canvas, note, w * 0.04f, h * 0.83f, u * 0.045f, red, bold, Paint.Align.LEFT)

        if (now < DriveState.eventUntil) {
            text(canvas, "이벤트 영상 보관", w * 0.5f, h * 0.27f, u * 0.08f, red, bold, Paint.Align.CENTER)
        }

        // ── 차선 이탈 경고: 빨간 테두리 + 방향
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

    private fun ring(c: Canvas, cx: Float, cy: Float, r: Float, value: Int, label: String) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = r * 0.07f
        p.color = amber
        val rect = RectF(cx - r, cy - r, cx + r, cy + r)
        c.drawArc(rect, 135f, 270f, false, p)
        text(c, value.toString(), cx, cy + r * 0.2f, r * 0.62f, amber, mono, Paint.Align.CENTER)
        text(c, label, cx, cy + r * 0.95f, r * 0.32f, amber, bold, Paint.Align.CENTER)
    }

    private fun drawWrapped(c: Canvas, s: String, r: RectF, size: Float, color: Int) {
        p.style = Paint.Style.FILL
        p.color = color
        p.textSize = size
        p.typeface = bold
        p.textAlign = Paint.Align.LEFT
        val pad = size * 0.5f
        val maxW = r.width() - pad * 2
        var y = r.top + pad + size
        for (para in s.split("\n")) {
            var rest = para
            while (rest.isNotEmpty()) {
                if (y > r.bottom - pad * 0.5f) return
                val n = p.breakText(rest, true, maxW, null).coerceAtLeast(1)
                c.drawText(rest.substring(0, n), r.left + pad, y, p)
                rest = rest.substring(n)
                y += size * 1.25f
            }
        }
    }

    /** 카메라 보기: 차선 인식에 쓰는 흑백 영상 + 찾은 차선(초록) + 중앙선(노랑) */
    private fun drawPreview(c: Canvas, bmp: android.graphics.Bitmap) {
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
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2f
        p.color = amber
        c.drawRect(box, p)
    }
}
