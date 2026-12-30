package com.carmode.app

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log

/** 시동 켜짐/꺼짐 때 실제로 하는 일들 */
object Actions {
    private const val TAG = "CarMode"
    private val handler = Handler(Looper.getMainLooper())

    /** 설정된 앱들을 순서대로 실행합니다. 마지막 앱이 화면 맨 위에 남습니다. */
    fun launchSequence(c: Context) {
        val ctx = c.applicationContext
        handler.removeCallbacksAndMessages(null)
        val gap = Prefs.launchGap(ctx) * 1000L
        val apps = Prefs.launchApps(ctx)
        apps.forEachIndexed { idx, pkg ->
            handler.postDelayed({ launchApp(ctx, pkg) }, idx * gap)
        }
        // HUD·블랙박스는 맨 마지막에 띄워 화면 맨 위에 남깁니다
        if (Prefs.driveOnStart(ctx)) {
            handler.postDelayed({
                try {
                    ctx.startActivity(
                        Intent(ctx, DriveActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "HUD 실행 실패", e)
                }
            }, apps.size * gap)
        }
    }

    fun launchApp(c: Context, pkg: String): Boolean {
        val i = c.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            c.startActivity(i); true
        } catch (e: Exception) {
            Log.w(TAG, "실행 실패: $pkg", e); false
        }
    }

    fun carOff(c: Context) {
        val ctx = c.applicationContext
        handler.removeCallbacksAndMessages(null)

        // 녹화 파일을 먼저 마무리하고 HUD를 닫습니다
        DriveService.stop(ctx)
        DriveState.finishRequested = true

        if (Prefs.goHome(ctx)) {
            try {
                ctx.startActivity(
                    Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) {
                Log.w(TAG, "홈 이동 실패", e)
            }
        }
        if (Prefs.killApps(ctx)) {
            handler.postDelayed({
                val am = ctx.getSystemService(ActivityManager::class.java)
                Prefs.launchApps(ctx).forEach { pkg ->
                    try { am.killBackgroundProcesses(pkg) } catch (_: Exception) { }
                }
            }, 1500)
        }
        if (Prefs.screenOff(ctx)) {
            handler.postDelayed({
                val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
                if (dpm.isAdminActive(ComponentName(ctx, AdminReceiver::class.java))) {
                    try { dpm.lockNow() } catch (_: Exception) { }
                }
            }, 3000)
        }
    }
}
