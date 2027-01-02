package com.carmode.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/** 티맵·카카오맵·네이버지도 등에서 '공유'로 받은 장소를 태블릿으로 넘깁니다. */
class ShareReceiverActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        val body = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        val text = if (subject.isNotEmpty() && !body.contains(subject)) "$subject\n$body".trim() else body

        when {
            text.isEmpty() -> toast("공유된 내용이 없어요")
            Prefs.role(this) == Prefs.ROLE_TABLET -> Relay.openDestination(this, text)
            Prefs.role(this) == Prefs.ROLE_HUD -> {
                Relay.handleIncoming(this, System.currentTimeMillis(), text)
                toast("HUD 목적지로 정했어요: ${Relay.parse(text).name}")
            }
            Prefs.role(this) == Prefs.ROLE_PHONE -> {
                Relay.setPending(this, text)
                CarService.start(this, CarService.ACTION_REFRESH)
                toast("태블릿으로 보냈어요: ${Relay.parse(text).name}")
            }
            else -> toast("카모드 앱에서 기기 역할을 '폰'으로 먼저 선택해 주세요")
        }
        finish()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
