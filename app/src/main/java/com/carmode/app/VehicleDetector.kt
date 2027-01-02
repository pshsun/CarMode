package com.carmode.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import kotlin.math.abs
import kotlin.math.roundToInt

/** 앞에 보이는 차 한 대. lane: -1 왼쪽 차로, 0 내 차로, +1 오른쪽 차로 */
class Vehicle(
    val lane: Int,
    val distM: Float,
    /** 내 차로 가운데 기준 가로 위치(m), +면 오른쪽 */
    val lateralM: Float,
    val kind: String,
    /** 영상 안 상자 (0~1): 왼, 위, 오른, 아래 */
    val l: Float, val t: Float, val r: Float, val b: Float,
)

/**
 * 상자 크기·위치로 거리와 차로를 어림합니다.
 * 차 폭(승용 1.8m, 트럭·버스 2.5m)이 화면에서 얼마나 넓게 보이는지로 거리를 구하고,
 * 가로 위치로 어느 차로인지 정합니다. 휴대폰 기본 카메라(가로 화각 약 66°) 기준입니다.
 */
object VehicleGeom {
    /** 초점거리 ÷ 영상 폭 */
    const val F = 0.77f
    const val LANE_W = 3.5f
    const val MAX_DIST = 80f

    fun widthM(kind: String) = when (kind) {
        "truck", "bus" -> 2.5f
        "motorcycle", "bicycle" -> 0.8f
        else -> 1.8f
    }

    /**
     * @param centerX 영상 안에서 내 차 가운데의 가로 위치 (0~1)
     * @param ownOffset 차선 인식이 본 내 차 치우침 (차로 폭 대비, +면 오른쪽)
     */
    fun place(l: Float, t: Float, r: Float, b: Float, kind: String, centerX: Float, ownOffset: Float): Vehicle? {
        val bw = r - l
        if (bw < 0.015f || bw > 0.95f) return null
        // 화면 아래를 꽉 채우는 큰 상자는 내 차 보닛·대시보드일 때가 많음
        if (b > 0.98f && bw > 0.6f) return null
        val dist = F * widthM(kind) / bw
        if (dist > MAX_DIST) return null
        val cx = (l + r) / 2f
        val lateral = (cx - centerX) * dist / F + ownOffset * LANE_W
        val lane = (lateral / LANE_W).roundToInt()
        if (abs(lane) > 1) return null
        return Vehicle(lane, dist, lateral, kind, l, t, r, b)
    }

    /** 차로마다 가까운 차 몇 대만 남김 (그림이 복잡해지지 않게) */
    fun tidy(list: List<Vehicle>): List<Vehicle> =
        list.groupBy { it.lane }.values.flatMap { g -> g.sortedBy { it.distM }.take(if (g.first().lane == 0) 3 else 2) }
}

/**
 * 카메라 영상에서 차·트럭·버스·오토바이를 찾습니다. (EfficientDet-Lite0, 기기 안에서만 처리)
 * 모델 파일이 없거나 이 기기에서 못 돌리면 ok=false가 되고, 앱은 앞차 표시 없이 그대로 동작합니다.
 */
class VehicleDetector(c: Context) {
    companion object {
        const val MODEL = "efficientdet_lite0.tflite"
        private const val TAG = "VehicleDetector"
        val KINDS = listOf("car", "truck", "bus", "motorcycle")
    }

    private val lock = Any()
    private var det: ObjectDetector? = null
    val ok get() = det != null
    var error: String? = null
        private set

    init {
        try {
            val opts = ObjectDetector.ObjectDetectorOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
                .setRunningMode(RunningMode.IMAGE)
                .setMaxResults(10)
                .setScoreThreshold(0.35f)
                .setCategoryAllowlist(KINDS)
                .build()
            det = ObjectDetector.createFromOptions(c, opts)
            Log.i(TAG, "차량 인식 준비됨")
        } catch (e: Throwable) {
            error = e.javaClass.simpleName
            Log.w(TAG, "차량 인식을 켜지 못했어요", e)
        }
    }

    /** 똑바로 세운 영상에서 찾은 상자들 (0~1 좌표) */
    fun detect(upright: Bitmap): List<Pair<String, FloatArray>> {
        synchronized(lock) {
            val d = det ?: return emptyList()
            val res = d.detect(BitmapImageBuilder(upright).build())
            val w = upright.width.toFloat()
            val h = upright.height.toFloat()
            val out = ArrayList<Pair<String, FloatArray>>()
            for (x in res.detections()) {
                val cat = x.categories().firstOrNull() ?: continue
                val bb = x.boundingBox()
                out += cat.categoryName() to floatArrayOf(bb.left / w, bb.top / h, bb.right / w, bb.bottom / h)
            }
            return out
        }
    }

    fun close() {
        synchronized(lock) {
            try { det?.close() } catch (_: Throwable) {}
            det = null
        }
    }
}

/** 카메라 영상을 똑바로 세움 */
fun Bitmap.rotated(deg: Int): Bitmap {
    if (deg % 360 == 0) return this
    val m = Matrix()
    m.postRotate(deg.toFloat())
    return Bitmap.createBitmap(this, 0, 0, width, height, m, true)
}
