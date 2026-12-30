package com.carmode.app

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * 내비(기본 티맵)가 띄우는 알림의 글자를 읽어 HUD에 보여줍니다.
 * 내비가 알림에 글자를 넣지 않으면(그림만 쓰면) 아무것도 표시되지 않습니다.
 */
class NavListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != Prefs.navPkg(this)) return
        val ex = sbn.notification.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
        val big = ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
        val body = if (!big.isNullOrEmpty()) big else text
        val msg = listOfNotNull(title, body).filter { it.isNotEmpty() }.joinToString("\n")
        if (msg.isNotEmpty()) {
            DriveState.navText = msg
            DriveState.navTime = System.currentTimeMillis()
            Prefs.putStr(this, "last_nav_text", msg)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName == Prefs.navPkg(this)) DriveState.navText = null
    }
}
