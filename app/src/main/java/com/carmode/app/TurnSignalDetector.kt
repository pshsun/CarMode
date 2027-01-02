package com.carmode.app

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log

/**
 * 방향지시등 '딸깍 딸깍' 소리 감지.
 * 마이크 소리를 10ms 단위로 잘라, 갑자기 튀는 짧은 소리(딸깍)를 찾고
 * 그 간격이 깜빡이처럼 일정하게(한 주기 0.55~1.3초) 반복되면 '깜빡이 켜짐'으로 봅니다.
 */
class ClickRhythm(private val sensitivity: Int = 1) {
    private val frameMs = 10
    private var bg = 0.0
    private var prev = 0
    private var t = 0L                      // 지금까지 처리한 시간(ms)
    private val onsets = ArrayDeque<Long>()
    private var lastOnset = -1000L
    var lastDetect = -100_000L
        private set

    /** 감도: 0 낮음, 1 보통, 2 높음 → 배경 소리보다 몇 배 커야 '딸깍'으로 볼지 */
    private val ratio = when (sensitivity) { 0 -> 9.0; 2 -> 4.0; else -> 6.0 }

    /** 10ms 분량(16kHz면 160개) 샘플 처리. 반환: 이번에 깜빡이로 판단했는지 */
    fun process(buf: ShortArray, n: Int): Boolean {
        // 고역 통과(차 소음은 낮은 소리, 딸깍은 높은 소리) 후 에너지
        var e = 0.0
        for (i in 0 until n) {
            val x = buf[i].toInt()
            val d = (x - prev).toDouble()
            prev = x
            e += d * d
        }
        e /= n.coerceAtLeast(1)
        t += frameMs

        if (bg == 0.0) bg = e
        val isOnset = e > bg * ratio && e > 2_000.0 && t - lastOnset > 150
        if (isOnset) {
            lastOnset = t
            onsets.addLast(t)
        } else {
            bg = bg * 0.98 + e * 0.02  // 배경 소리는 천천히 따라감
        }
        while (onsets.isNotEmpty() && t - onsets.first() > 3_500) onsets.removeFirst()

        if (isOnset && rhythmic()) {
            lastDetect = t
            return true
        }
        return false
    }

    private fun rhythmic(): Boolean {
        val o = onsets.toList()
        // 딸깍-딸깍 두 번이 한 주기인 차: 두 칸 건너 간격이 일정
        if (o.size >= 5) {
            val p = (0 until o.size - 2).map { o[it + 2] - o[it] }.takeLast(3)
            if (p.all { it in 550..1300 } && p.max() - p.min() < 150) return true
        }
        // 한 주기에 한 번만 딸깍하는 차: 바로 옆 간격이 일정
        if (o.size >= 3) {
            val p = (0 until o.size - 1).map { o[it + 1] - o[it] }.takeLast(2)
            if (p.all { it in 550..1300 } && p.max() - p.min() < 120) return true
        }
        return false
    }

    /** 마지막 감지 후 이만큼(ms)은 켜진 것으로 봄 */
    fun activeWithin(ms: Long) = t - lastDetect < ms
}

/** 마이크를 열어 ClickRhythm으로 계속 듣는 작업 */
class TurnSignalDetector(private val sensitivity: Int) {
    @Volatile private var running = false
    private var rec: AudioRecord? = null

    /** 시작. 마이크를 못 열면 false */
    fun start(): Boolean {
        if (running) return true
        val rate = 16_000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val r = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 3200) * 2,
            )
        } catch (e: SecurityException) {
            return false
        } catch (e: Exception) {
            return false
        }
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            r.release()
            return false
        }
        rec = r
        running = true
        Thread {
            val core = ClickRhythm(sensitivity)
            val buf = ShortArray(160)
            try {
                r.startRecording()
                while (running) {
                    val n = r.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    if (core.process(buf, n)) {
                        DriveState.turnSignalUntil = System.currentTimeMillis() + 2500
                    }
                }
            } catch (e: Exception) {
                Log.w("CarMode", "깜빡이 감지 중단", e)
            } finally {
                try { r.stop() } catch (_: Exception) { }
                r.release()
            }
        }.apply { isDaemon = true; start() }
        return true
    }

    fun stop() {
        running = false
        rec = null
    }
}
