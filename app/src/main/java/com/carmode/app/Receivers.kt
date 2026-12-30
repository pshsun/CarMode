package com.carmode.app

import android.app.admin.DeviceAdminReceiver
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 기기가 켜지거나 앱이 업데이트되면 감지 서비스를 다시 띄웁니다. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (!Prefs.enabled(c)) return
        val boot = i.action == Intent.ACTION_BOOT_COMPLETED ||
            i.action == "android.intent.action.QUICKBOOT_POWERON"
        if (boot) Prefs.setCarMode(c, false)
        CarService.start(c, null, fromBoot = boot)
    }
}

/** '시동 꺼지면 화면 끄기'에 쓰는 기기 관리자 */
class AdminReceiver : DeviceAdminReceiver()
