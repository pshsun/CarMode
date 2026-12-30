package com.carmode.app

import android.graphics.Bitmap
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.random.Random

/**
 * 단순한 차선 인식.
 * 카메라 밝기(Y) 영상을 가로 160칸으로 줄이고, 화면 아래쪽(도로)에서
 * '양옆보다 밝은 가는 줄'을 찾은 뒤 왼쪽·오른쪽 차선을 직선으로 맞춥니다.
 * 좌표는 모두 줄인 영상의 픽셀 기준입니다.
 */
class LaneDetector {

    /** x = a * y + b */
    data class Line(val a: Float, val b: Float) {
        fun x(y: Float) = a * y + b
    }

    data class Result(
        val left: Line?,
        val right: Line?,
        /** 차선 가운데 대비 차량 위치. +면 오른쪽으로 치우침 */
        val offset: Float?,
        /** -1 왼쪽 이탈, +1 오른쪽 이탈, 0 정상 */
        val departure: Int,
        val w: Int,
        val h: Int,
        val roiTop: Int,
        val roiBottom: Int,
        val centerX: Float,
    ) {
        companion object {
            val NONE = Result(null, null, null, 0, 1, 1, 0, 0, 0.5f)
        }
    }

    /** 영상 안에서 차량 중앙의 가로 위치 (0~1) */
    var centerX = 0.5f
    /** 차선 폭 대비 이만큼 치우치면 이탈 */
    var threshold = 0.35f
    /** 도로를 보는 영역: 위쪽 경계와 아래쪽 경계 (영상 높이 비율) */
    var horizon = 0.55f
    var bottomFrac = 0.95f

    private val gw = 160
    private var gh = 90
    private var gray = IntArray(gw * gh)
    private val rnd = Random(7)
    /** 마지막으로 양쪽 차선을 다 봤을 때의 차선 폭 (한쪽만 보일 때 반대쪽 추정용) */
    private var lastLaneW = 0.8f * 160

    fun process(
        buf: ByteBuffer,
        rowStride: Int,
        pixelStride: Int,
        width: Int,
        height: Int,
        rotation: Int,
    ): Result {
        val rot = ((rotation % 360) + 360) % 360
        val sideways = rot == 90 || rot == 270
        val uw = if (sideways) height else width
        val uh = if (sideways) width else height
        val newGh = (gw * uh / uw).coerceIn(40, 240)
        if (newGh != gh || gray.size != gw * newGh) {
            gh = newGh
            gray = IntArray(gw * gh)
        }

        // 1) 똑바로 세운 방향으로 줄여서 읽기
        val limit = buf.limit()
        for (gy in 0 until gh) {
            val uy = gy * uh / gh
            for (gx in 0 until gw) {
                val ux = gx * uw / gw
                val sx: Int
                val sy: Int
                when (rot) {
                    90 -> { sx = uy; sy = height - 1 - ux }
                    180 -> { sx = width - 1 - ux; sy = height - 1 - uy }
                    270 -> { sx = width - 1 - uy; sy = ux }
                    else -> { sx = ux; sy = uy }
                }
                val idx = sy * rowStride + sx * pixelStride
                gray[gy * gw + gx] = if (idx in 0 until limit) buf.get(idx).toInt() and 0xFF else 0
            }
        }

        // 2) 줄마다 밝은 선 찾기
        val top = (gh * horizon).toInt().coerceIn(0, gh - 2)
        val bot = (gh * bottomFrac).toInt().coerceIn(top + 1, gh - 1)
        val cx = centerX * gw
        val lx = ArrayList<Float>(); val ly = ArrayList<Float>()
        val rx = ArrayList<Float>(); val ry = ArrayList<Float>()
        for (y in top..bot) {
            val f = (y - top).toFloat() / (bot - top).coerceAtLeast(1)
            val k = if (f > 0.5f) 3 else 2
            val row = y * gw
            var sum = 0
            for (x in 0 until gw) sum += gray[row + x]
            val mean = sum / gw
            val t = maxOf(14, mean / 6)
            val half = (0.12f + 0.45f * f) * gw
            var runStart = -1
            for (x in k until gw - k) {
                val v = gray[row + x]
                val ridge = v - gray[row + x - k] > t && v - gray[row + x + k] > t
                if (ridge && runStart < 0) runStart = x
                val last = x == gw - k - 1
                if ((!ridge || last) && runStart >= 0) {
                    val mid = (runStart + x - 1) / 2f
                    runStart = -1
                    val d = mid - cx
                    if (abs(d) > half || abs(d) < 0.02f * gw) continue
                    if (d < 0) { lx.add(mid); ly.add(y.toFloat()) } else { rx.add(mid); ry.add(y.toFloat()) }
                }
            }
        }

        // 3) 직선 맞추기
        val left = fit(lx, ly, true)
        val right = fit(rx, ry, false)

        // 4) 이탈 판단
        val yb = bot.toFloat()
        var offset: Float? = null
        var dep = 0
        var xl: Float? = null
        var xr: Float? = null
        if (left != null && right != null) {
            val l = left.x(yb)
            val r = right.x(yb)
            val laneW = r - l
            if (laneW > gw * 0.25f && laneW < gw * 2.5f) {
                xl = l; xr = r
                lastLaneW = 0.8f * lastLaneW + 0.2f * laneW
            } else if ((l + r) / 2f < cx) {
                // 두 선이 겹침 = 한 선이 중앙을 넘나드는 중. 아래쪽 위치로 어느 쪽 선인지 판단
                xl = l; xr = l + lastLaneW
            } else {
                xr = r; xl = r - lastLaneW
            }
        } else if (left != null) {
            xl = left.x(yb); xr = xl + lastLaneW
        } else if (right != null) {
            xr = right.x(yb); xl = xr - lastLaneW
        }
        if (xl != null && xr != null) {
            val o = (cx - (xl + xr) / 2f) / (xr - xl)
            offset = o
            if (o > threshold) dep = 1 else if (o < -threshold) dep = -1
        }
        return Result(left, right, offset, dep, gw, gh, top, bot, centerX)
    }

    private fun slopeOk(a: Float, leftSide: Boolean) =
        if (leftSide) a in -6f..0.4f else a in -0.4f..6f

    private fun fit(xs: List<Float>, ys: List<Float>, leftSide: Boolean): Line? {
        val n = xs.size
        if (n < 8) return null
        var best: Line? = null
        var bestCount = 0
        repeat(60) {
            val i = rnd.nextInt(n)
            val j = rnd.nextInt(n)
            val dy = ys[j] - ys[i]
            if (abs(dy) < 4f) return@repeat
            val a = (xs[j] - xs[i]) / dy
            if (!slopeOk(a, leftSide)) return@repeat
            val b = xs[i] - a * ys[i]
            var c = 0
            for (k in 0 until n) if (abs(xs[k] - (a * ys[k] + b)) < 2f) c++
            if (c > bestCount) { bestCount = c; best = Line(a, b) }
        }
        val bl = best ?: return null
        if (bestCount < 8) return null

        // 맞은 점들로 최소제곱 다듬기
        var sy = 0.0; var sx = 0.0; var syy = 0.0; var sxy = 0.0
        var m = 0
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (k in 0 until n) {
            if (abs(xs[k] - bl.x(ys[k])) < 2f) {
                val y = ys[k].toDouble(); val x = xs[k].toDouble()
                sy += y; sx += x; syy += y * y; sxy += x * y; m++
                if (ys[k] < minY) minY = ys[k]
                if (ys[k] > maxY) maxY = ys[k]
            }
        }
        if (maxY - minY < 6f) return null  // 너무 짧은 선은 믿지 않음
        val den = m * syy - sy * sy
        if (m < 8 || abs(den) < 1e-6) return bl
        val a = ((m * sxy - sy * sx) / den).toFloat()
        val b = ((sx - a * sy) / m).toFloat()
        return if (slopeOk(a, leftSide)) Line(a, b) else bl
    }

    /** '카메라 보기'용 흑백 미리보기 */
    fun previewBitmap(): Bitmap {
        val px = IntArray(gw * gh)
        for (i in px.indices) {
            val g = gray[i]
            px[i] = (0xFF shl 24) or (g shl 16) or (g shl 8) or g
        }
        return Bitmap.createBitmap(px, gw, gh, Bitmap.Config.ARGB_8888)
    }
}
