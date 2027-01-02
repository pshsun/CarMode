package com.carmode.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 접근성으로 티맵 화면의 "도착 69km 오후 6:49"를 읽습니다.
 * 티맵 화면의 글자만 읽고, 다른 앱 화면은 읽지 않습니다(설정 파일에서 티맵으로 제한).
 * - 폰: 읽은 값을 바로 HUD에 씀 (그 뒤엔 달린 거리만큼 줄여 감)
 * - 태블릿: 읽은 값을 폰으로 보냄
 */
class TmapReader : AccessibilityService() {

    private var lastRead = 0L
    private var lastSent = 0L
    private var lastKey = ""

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastRead < 1500) return
        lastRead = now
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != Prefs.navPkg(this)) return
        val texts = ArrayList<String>()
        collect(root, texts, 0)
        val info = TmapParse.parse(texts) ?: return
        Prefs.putStr(this, "last_tmap_read", info.label())

        if (Prefs.role(this) == Prefs.ROLE_TABLET) {
            // 바뀌었거나 10초 지났으면 폰으로 보냄
            val key = info.label()
            if (key != lastKey || now - lastSent > 10_000) {
                lastKey = key
                lastSent = now
                val dest = DriveState.navText
                val ctx: Context = applicationContext
                Thread { Relay.pushNav(ctx, info, dest) }.start()
            }
        }
        NavInfo.update(info, fromTablet = false)
    }

    private fun collect(n: AccessibilityNodeInfo, out: MutableList<String>, depth: Int) {
        if (depth > 40) return
        n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            collect(c, out, depth + 1)
        }
    }

    override fun onInterrupt() {}
}

/** 티맵 화면 글자에서 남은 거리와 도착 시각 찾기 */
object TmapParse {
    data class Info(val remainKm: Double, val eta: String?) {
        fun label(): String {
            val d = if (remainKm >= 1) String.format(java.util.Locale.US, "%.1fkm", remainKm) else "${(remainKm * 1000).toInt()}m"
            return if (eta != null) "$d · $eta" else d
        }
    }

    private val distRe = Regex("""(\d+(?:[.,]\d+)?)\s?(km|㎞|m)(?![a-z])""")
    private val etaRe = Regex("""(오전|오후)\s?(\d{1,2})\s?[:시]\s?(\d{1,2})""")

    fun parse(texts: List<String>): Info? {
        val joined = texts.joinToString(" ")
        val i = joined.indexOf("도착")
        if (i < 0) return null
        val tail = joined.substring(i, minOf(joined.length, i + 80))
        val dm = distRe.find(tail) ?: return null
        val num = dm.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val km = if (dm.groupValues[2] == "m") num / 1000.0 else num
        val em = etaRe.find(tail) ?: etaRe.find(joined)
        val eta = em?.let { "${it.groupValues[1]} ${it.groupValues[2]}:${it.groupValues[3].padStart(2, '0')}" }
        return Info(km, eta)
    }
}

/** HUD에 보여줄 남은 거리·도착 시각. 읽은 뒤에는 달린 거리(NOW)만큼 빼서 줄여 감 */
object NavInfo {
    @Volatile var remainKm = 0.0
    @Volatile var baseNowKm = 0.0
    @Volatile var eta: String? = null
    @Volatile var at = 0L
    @Volatile var fromTablet = false

    fun update(info: TmapParse.Info, fromTablet: Boolean) {
        // 태블릿 값이 최근(30초 안)에 왔으면 폰에서 읽은 값으로 덮지 않음
        if (!fromTablet && this.fromTablet && System.currentTimeMillis() - at < 30_000) return
        remainKm = info.remainKm
        baseNowKm = DriveState.nowKm
        eta = info.eta
        at = System.currentTimeMillis()
        this.fromTablet = fromTablet
    }

    /** 지금 보여줄 글자 (없으면 null). 30분 넘게 새 값이 없으면 숨김 */
    fun text(): String? {
        if (at == 0L || System.currentTimeMillis() - at > 30 * 60_000L) return null
        val left = (remainKm - (DriveState.nowKm - baseNowKm)).coerceAtLeast(0.0)
        val d = if (left >= 1) String.format(java.util.Locale.US, "%.1fkm", left) else "${(left * 1000).toInt()}m"
        return "남은 $d" + (eta?.let { " · $it 도착" } ?: "")
    }

    fun clear() { at = 0L }

    /** 지금 남은 거리(km). 정보가 없으면 -1 */
    fun currentLeft(): Double {
        if (at == 0L || System.currentTimeMillis() - at > 30 * 60_000L) return -1.0
        return (remainKm - (DriveState.nowKm - baseNowKm)).coerceAtLeast(0.0)
    }
}
