package com.carmode.app

import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager

/** 화면을 켜고(잠금 해제를 요청하고) 설정된 앱들을 순서대로 띄운 뒤 사라지는 투명 화면 */
class LaunchActivity : Activity() {
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        val km = getSystemService(KeyguardManager::class.java)
        if (km.isKeyguardLocked) {
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = go()
                override fun onDismissCancelled() = go()
                override fun onDismissError() = go()
            })
        } else {
            go()
        }
    }

    private fun go() {
        if (started) return
        started = true
        Actions.launchSequence(this)
        window.decorView.postDelayed({ finish() }, 1000)
    }
}
