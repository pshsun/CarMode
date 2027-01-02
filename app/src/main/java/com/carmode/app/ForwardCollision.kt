package com.carmode.app

import kotlin.math.abs

/**
 * 전방 추돌 경고 판단.
 * 내 차로의 가장 가까운 앞차 거리를 부드럽게 따라가며 '가까워지는 속도'를 구하고,
 *  - 지금 속도 차이로 부딪히기까지 남은 시간(TTC)이 ttcLimit초보다 짧거나
 *  - 앞차와의 시간 간격이 0.5초보다 짧으면
 * 두 번 연속(약 0.5초) 그럴 때 경고합니다. 25km/h 미만(막힘·정차)에서는 울리지 않습니다.
 */
class ForwardCollision {
    /** 민감도 (인식·판단 지연 0.4~0.5초 포함): 빠르게 3.0 / 보통 2.4 / 늦게 1.9 → 실제 경고는 약 2.5 / 2.0 / 1.5초 전 */
    var ttcLimit = 2.4f
    var minSpeedKmh = 25f

    /** 마지막 계산 값 (화면 표시·시험용) */
    var distM = -1f
        private set
    var closingMps = 0f
        private set
    var ttc = Float.POSITIVE_INFINITY
        private set

    private var lastT = 0L
    private var hits = 0

    fun reset() {
        distM = -1f; closingMps = 0f; ttc = Float.POSITIVE_INFINITY; lastT = 0L; hits = 0
    }

    /** @return true 이면 지금 경고 */
    fun update(nearestM: Float?, speedKmh: Float, tMs: Long): Boolean {
        if (nearestM == null) {
            if (tMs - lastT > 1000) reset()
            hits = 0
            return false
        }
        val jump = distM >= 0 && abs(nearestM - distM) > maxOf(8f, distM * 0.45f)
        if (distM < 0 || tMs - lastT > 1000 || jump) {
            // 처음 보거나, 오래 놓쳤거나, 다른 차로 바뀜 → 새로 따라가기
            distM = nearestM; closingMps = 0f; lastT = tMs; hits = 0
            ttc = Float.POSITIVE_INFINITY
            return false
        }
        val dt = (tMs - lastT).coerceAtLeast(50) / 1000f
        val nd = distM + 0.7f * (nearestM - distM)
        val r = (distM - nd) / dt
        closingMps += 0.5f * (r - closingMps)
        distM = nd
        lastT = tMs

        val v = speedKmh / 3.6f
        ttc = if (closingMps > 1f) distM / closingMps else Float.POSITIVE_INFINITY
        if (speedKmh < minSpeedKmh) { hits = 0; return false }
        val headway = distM / v
        val danger = ttc < ttcLimit || headway < 0.5f
        hits = if (danger) hits + 1 else 0
        return hits >= 2
    }
}
