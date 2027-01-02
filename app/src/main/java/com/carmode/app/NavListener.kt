package com.carmode.app

import android.app.Notification
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/**
 * 내비(기본 티맵) 알림에서 글자를 모아 HUD에 보여줍니다.
 * 일반 알림 글자뿐 아니라, 티맵처럼 직접 꾸민 알림 화면 속 글자까지 읽습니다.
 * "경로주행" 같은 뻔한 제목은 빼고, 남은 글자(목적지·남은 거리·회전 안내 등)를 한 줄로 만듭니다.
 */
class NavListener : NotificationListenerService() {

    companion object {
        private val GENERIC = setOf(
            "경로주행", "경로주행중", "경로안내", "경로안내중", "길안내", "길안내중", "안내중", "주행중",
            "tmap", "티맵", "tmap경로주행", "tmap내비", "tmap주행중",
        )

        fun isGeneric(s: String): Boolean {
            val n = s.replace(" ", "").replace("-", "").lowercase()
            return n.length <= 1 || n in GENERIC
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != Prefs.navPkg(this)) return
        val n = sbn.notification ?: return
        val texts = LinkedHashSet<String>()
        fun add(cs: CharSequence?) {
            cs?.toString()?.split("\n")?.map { it.trim() }?.filter { it.isNotEmpty() }?.forEach { texts.add(it) }
        }

        n.extras?.let { ex ->
            add(ex.getCharSequence(Notification.EXTRA_TITLE))
            add(ex.getCharSequence(Notification.EXTRA_TITLE_BIG))
            add(ex.getCharSequence(Notification.EXTRA_TEXT))
            add(ex.getCharSequence(Notification.EXTRA_BIG_TEXT))
            add(ex.getCharSequence(Notification.EXTRA_SUB_TEXT))
            add(ex.getCharSequence(Notification.EXTRA_INFO_TEXT))
            add(ex.getCharSequence(Notification.EXTRA_SUMMARY_TEXT))
            ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { add(it) }
        }
        add(n.tickerText)

        // 직접 꾸민 알림 화면(RemoteViews) 속 글자
        @Suppress("DEPRECATION")
        val rv = n.bigContentView ?: n.contentView
        if (rv != null) {
            try {
                val v = rv.apply(this, FrameLayout(this))
                collect(v) { add(it) }
            } catch (_: Exception) { }
        }

        val all = texts.toList()
        Prefs.putStr(this, "last_nav_text", all.joinToString(" / "))
        val useful = all.filter { !isGeneric(it) }
        if (useful.isNotEmpty()) {
            DriveState.navText = pickDestination(useful)
            maybeOpenHud(useful)
            DriveState.navInfo = pickInfo(useful)
            DriveState.navTime = System.currentTimeMillis()
        }
    }

    /**
     * 티맵 알림은 "출발지 > 목적지" 모양이라, 화살표 뒤(마지막) 부분을 목적지로 씁니다.
     * 화살표가 없으면 첫 번째 쓸만한 글자를 씁니다.
     */
    private fun pickDestination(useful: List<String>): String {
        for (t in useful) {
            val arrow = listOf(">", "→", "▶", "➔").firstOrNull { t.contains(it) } ?: continue
            val d = t.substringAfterLast(arrow).trim()
            if (d.isNotEmpty() && !isGeneric(d)) return d
        }
        return useful.first()
    }

    private val handler = Handler(Looper.getMainLooper())
    private var hudDest: String? = null  // 이번 길안내에서 HUD를 이미 띄운 목적지

    /**
     * 티맵 길안내가 새로 시작되면(출발 > 목적지 알림이 처음 뜨면) 3초 뒤 HUD를 띄움.
     * 같은 길안내 중에는 다시 띄우지 않고, 목적지가 바뀌면 다시 띄움.
     */
    private var fwdDest: String? = null

    /**
     * 폰(핫스팟) 역할: 티맵에서 목적지를 새로 정하거나 바꾸면 태블릿으로 자동 전달.
     * 방금(2분 안) 공유로 보낸 목적지가 있으면 그것이 더 정확하므로 덮지 않음.
     */
    private fun maybeForward(dest: String) {
        if (Prefs.role(this) != Prefs.ROLE_PHONE || !Prefs.bool(this, "fwd_nav_dest", true)) return
        if (dest == fwdDest) return
        fwdDest = dest
        val sp = Prefs.sp(this)
        val sharedRecently = !sp.getBoolean("pending_from_nav", false) &&
            System.currentTimeMillis() - sp.getLong("pending_id", 0) < 2 * 60_000L
        if (sharedRecently) return
        Relay.setPending(this, dest, fromNav = true)
    }

    private fun maybeOpenHud(useful: List<String>) {
        val route = useful.any { t -> listOf(">", "→", "➔").any { t.contains(it) } }
        if (!route) return
        val dest = DriveState.navText ?: return
        maybeForward(dest)
        if (!Prefs.bool(this, "hud_on_nav", true)) return
        if (dest == hudDest) return
        hudDest = dest
        handler.postDelayed({
            try {
                startActivity(Intent(this, DriveActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                Log.w("CarMode", "HUD 띄우기 실패 (다른 앱 위에 표시 권한 확인)", e)
            }
        }, 3000)
    }

    /** 남은 거리·도착 시간: "도착/남은/잔여"가 든 글자, 없으면 km·시각·분 글자를 찾아 모음 */
    private fun pickInfo(useful: List<String>): String? {
        val route = listOf(">", "→", "▶", "➔")
        val cand = useful.filter { t -> route.none { t.contains(it) } }
        val direct = cand.filter { it.contains("도착") || it.contains("남은") || it.contains("잔여") }
        if (direct.isNotEmpty()) return direct.distinct().joinToString(" · ").take(60)
        val all = cand.joinToString(" ")
        val km = Regex("""\d+(?:\.\d+)?\s?km""").find(all)?.value
        val clock = Regex("""(오전|오후|AM|PM)\s?\d{1,2}:\d{2}""").find(all)?.value
        val mins = Regex("""\d+\s?시간(\s?\d+\s?분)?|\d+\s?분""").find(all)?.value
        val parts = listOfNotNull(km?.let { "남은 $it" }, mins?.let { "$it 남음" }, clock?.let { "$it 도착" })
        return if (parts.isEmpty()) null else parts.joinToString(" · ")
    }

    private fun collect(v: View, out: (CharSequence?) -> Unit) {
        if (v is TextView) {
            out(v.text)
        } else if (v is ViewGroup) {
            for (i in 0 until v.childCount) collect(v.getChildAt(i), out)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName == Prefs.navPkg(this)) {
            DriveState.navText = null
            DriveState.navInfo = null
            hudDest = null  // 길안내 끝 → 다음 길안내 때 다시 띄움
            fwdDest = null
            if (!NavInfo.fromTablet) NavInfo.clear()
            handler.removeCallbacksAndMessages(null)
        }
    }
}
