package com.carmode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Random
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/** 휴대폰 없이 검사할 수 있는 계산 부분 테스트 (GitHub 빌드 때마다 실행) */
class LogicTest {

    // ---------- 차선 인식 ----------

    /** 640x480 도로 영상: 흰 차선 2개, shift만큼 차가 오른쪽으로 치우침 */
    private fun road(shift: Int): ByteBuffer {
        val w = 640; val h = 480
        val rnd = Random(3)
        val buf = ByteBuffer.allocate(w * h)
        val vx = 320 - shift / 3; val vy = 250
        for (y in 0 until h) for (x in 0 until w) {
            var v = 70 + rnd.nextInt(16) - 8
            if (y >= vy) {
                val t = (y - vy).toFloat() / (h - vy)
                val lx = (vx + t * (60 - shift - vx)).roundToInt()
                val rx = (vx + t * (580 - shift - vx)).roundToInt()
                val half = (2 + t * 8).roundToInt()
                if (abs(x - lx) <= half || abs(x - rx) <= half) v = 210
            }
            buf.put(y * w + x, v.toByte())
        }
        return buf
    }

    @Test fun lane_centered_noWarning() {
        val r = LaneDetector().process(road(0), 640, 1, 640, 480, 0)
        assertNotNull(r.left); assertNotNull(r.right)
        assertEquals(0, r.departure)
    }

    @Test fun lane_driftRight_warns() {
        val r = LaneDetector().process(road(200), 640, 1, 640, 480, 0)
        assertEquals(1, r.departure)
    }

    @Test fun lane_driftLeft_warns() {
        val r = LaneDetector().process(road(-200), 640, 1, 640, 480, 0)
        assertEquals(-1, r.departure)
    }

    @Test fun lane_emptyRoad_noLines() {
        val b = ByteBuffer.allocate(640 * 480)
        for (i in 0 until 640 * 480) b.put(i, 70)
        val r = LaneDetector().process(b, 640, 1, 640, 480, 0)
        assertNull(r.left); assertNull(r.right); assertEquals(0, r.departure)
    }

    // ---------- 깜빡이 소리 ----------

    private fun audio(clicks: List<Double>, seed: Long): ShortArray {
        val sr = 16000; val n = 10 * sr
        val r = Random(seed); val out = DoubleArray(n)
        var lp = 0.0
        for (i in 0 until n) { lp = 0.995 * lp + r.nextGaussian() * 30; out[i] = lp * 8 + r.nextGaussian() * 45 }
        for (c in clicks) {
            val s = (c * sr).toInt()
            for (k in 0 until 320) if (s + k < n) out[s + k] += 3000 * exp(-k / 40.0) * (if (k % 2 == 0) 1 else -1)
        }
        return ShortArray(n) { out[it].coerceIn(-32000.0, 32000.0).toInt().toShort() }
    }

    private fun detections(a: ShortArray): Int {
        val c = ClickRhythm(1); var count = 0; var i = 0
        while (i + 160 <= a.size) { if (c.process(a.copyOfRange(i, i + 160), 160)) count++; i += 160 }
        return count
    }

    @Test fun turnSignal_detected() {
        val tt = mutableListOf<Double>(); var t = 1.0
        while (t < 9) { tt.add(t); tt.add(t + 0.38); t += 0.8 }
        assertTrue(detections(audio(tt, 1)) > 5)
    }

    @Test fun turnSignal_quietRoad_none() {
        assertEquals(0, detections(audio(emptyList(), 2)))
    }

    // ---------- 티맵 화면 글자 ----------

    @Test fun tmap_parse() {
        val a = TmapParse.parse(listOf("TG", "689m", "도착", "69km", "오후 6:49"))
        assertEquals(69.0, a!!.remainKm, 0.01); assertEquals("오후 6:49", a.eta)
        val b = TmapParse.parse(listOf("도착", "850m", "오전 9:05"))
        assertEquals(0.85, b!!.remainKm, 0.001)
        assertNull(TmapParse.parse(listOf("689m", "SK주유소")))
    }

    @Test fun tmap_genericWords() {
        assertTrue(NavListener.isGeneric("경로주행"))
        assertTrue(NavListener.isGeneric("경로 안내 중"))
        assertFalse(NavListener.isGeneric("서울역"))
    }

    // ---------- 공유 글자 해석 ----------

    @Test fun share_parse() {
        val d = Relay.parse("[TMAP] 스타벅스 강남점\n서울 강남구 강남대로 390\nhttps://tmap.life/abc")
        assertEquals("스타벅스 강남점", d.name)
        assertEquals("https://tmap.life/abc", d.url)
        val e = Relay.parse("서울역\n서울 용산구 한강대로 405\n37.5547, 126.9707")
        assertEquals(37.5547, e.lat!!, 1e-6); assertEquals(126.9707, e.lng!!, 1e-6)
    }

    // ---------- 제한속도 ----------

    @Test fun speedLimit_maxspeedText() {
        val m = SpeedLimit::class.java.getDeclaredMethod("parseMaxspeed", String::class.java).apply { isAccessible = true }
        assertEquals(60, m.invoke(SpeedLimit, "60"))
        assertEquals(80, m.invoke(SpeedLimit, "80 km/h"))
        assertEquals(48, m.invoke(SpeedLimit, "30 mph"))
        assertEquals(0, m.invoke(SpeedLimit, "KR:urban"))
    }

    @Test fun speedLimit_csvSplit() {
        val m = SpeedLimit::class.java.getDeclaredMethod("splitCsv", String::class.java).apply { isAccessible = true }
        assertEquals(listOf("a", "b,c", "", "d\"e", "37.5"), m.invoke(SpeedLimit, "a,\"b,c\",,\"d\"\"e\",37.5"))
    }

    // ---------- 앞차 거리·차로 ----------

    @Test fun vehicleAheadSameLane() {
        // 폭 0.063 = 약 22m 앞, 가운데
        val v = VehicleGeom.place(0.4685f, 0.5f, 0.5315f, 0.56f, "car", 0.5f, 0f)!!
        assertEquals(0, v.lane)
        assertTrue(v.distM in 20f..24f)
    }

    @Test fun vehicleLeftAndRightLane() {
        // 20m 앞에서 왼쪽으로 3.5m → 화면에서 (3.5*0.77/20)=0.135 왼쪽
        val l = VehicleGeom.place(0.365f - 0.035f, 0.5f, 0.365f + 0.035f, 0.56f, "car", 0.5f, 0f)!!
        assertEquals(-1, l.lane)
        val r = VehicleGeom.place(0.635f - 0.035f, 0.5f, 0.635f + 0.035f, 0.56f, "car", 0.5f, 0f)!!
        assertEquals(1, r.lane)
    }

    @Test fun vehicleOwnOffsetShiftsLane() {
        // 내 차가 차로 오른쪽으로 0.4 치우친 상태에서 살짝 왼쪽 앞차는 여전히 내 차로
        val v = VehicleGeom.place(0.42f, 0.5f, 0.49f, 0.56f, "car", 0.5f, 0.4f)!!
        assertEquals(0, v.lane)
    }

    @Test fun vehicleRejectsHoodAndFar() {
        assertNull(VehicleGeom.place(0.1f, 0.6f, 0.9f, 0.99f, "car", 0.5f, 0f))
        assertNull(VehicleGeom.place(0.495f, 0.5f, 0.505f, 0.51f, "car", 0.5f, 0f))
    }

    @Test fun tidyKeepsNearest() {
        val list = (1..6).map { Vehicle(0, it * 10f, 0f, "car", 0f, 0f, 0f, 0f) } +
            (1..4).map { Vehicle(1, it * 10f, 3.5f, "car", 0f, 0f, 0f, 0f) }
        val t = VehicleGeom.tidy(list)
        assertEquals(3, t.count { it.lane == 0 })
        assertEquals(2, t.count { it.lane == 1 })
        assertEquals(10f, t.filter { it.lane == 0 }.minOf { it.distM })
    }

    // ---------- 전방 추돌 경고 ----------

    @Test fun fcwWarnsWhenClosingFast() {
        val f = ForwardCollision()
        var warned = false
        // 80km/h, 앞차가 30m에서 초당 10m씩 가까워짐 (0.25초마다 인식)
        for (i in 0..14) {
            val t = i * 250L
            val d = 30f - 10f * (t / 1000f)
            if (f.update(d, 80f, t)) warned = true
        }
        assertTrue(warned)
    }

    @Test fun fcwQuietWhenFollowingSteadily() {
        val f = ForwardCollision()
        var warned = false
        // 80km/h, 30m 거리 유지, 인식 오차 ±1.5m
        for (i in 0..40) {
            val d = 30f + if (i % 2 == 0) 1.5f else -1.5f
            if (f.update(d, 80f, i * 250L)) warned = true
        }
        assertFalse(warned)
    }

    @Test fun fcwTailgating() {
        val f = ForwardCollision()
        var last = false
        for (i in 0..4) last = f.update(8f, 90f, i * 250L)
        assertTrue(last)
    }

    @Test fun fcwSilentInTraffic() {
        val f = ForwardCollision()
        var warned = false
        for (i in 0..14) if (f.update(10f - i * 0.5f, 15f, i * 250L)) warned = true
        assertFalse(warned)
    }

    @Test fun fcwNewTargetResets() {
        val f = ForwardCollision()
        for (i in 0..5) f.update(40f, 80f, i * 250L)
        // 끼어든 차가 갑자기 12m에 나타나도 첫 순간엔 바로 울리지 않음 (흔들림 방지)
        assertFalse(f.update(12f, 80f, 6 * 250L))
    }
}
