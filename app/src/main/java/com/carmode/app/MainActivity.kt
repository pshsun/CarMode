package com.carmode.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

/** 설정 화면 (화면 구성은 코드로만 만들어 별도 레이아웃 파일이 없습니다) */
class MainActivity : Activity() {

    companion object {
        private const val REQ_CAMERA_CSV = 20
    }

    private lateinit var root: LinearLayout
    private val admin by lazy { ComponentName(this, AdminReceiver::class.java) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "카모드 · 차량 자동 실행"
        if (Prefs.enabled(this)) CarService.start(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(8), px(16), px(48))
        }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        build()
    }

    private fun build() {
        root.removeAllViews()
        val me = this

        // ---------- 상태 ----------
        header("지금 상태")
        label(if (Prefs.carMode(me)) "🚗 차량 모드 켜짐" else "⏸ 차량 모드 꺼짐", 19f, true)
        label("현재 충전: " + CarService.plugName(CarService.plugType(me)))
        row(
            button("시동 켜짐 테스트") {
                CarService.start(me, CarService.ACTION_START_CAR)
                root.postDelayed({ build() }, 800)
            },
            button("시동 꺼짐 테스트") {
                CarService.start(me, CarService.ACTION_STOP_CAR)
                root.postDelayed({ build() }, 800)
            },
        )
        toggle("충전 연결/해제로 자동 실행", Prefs.enabled(me)) { on ->
            Prefs.putBool(me, "enabled", on)
            if (on) CarService.start(me) else stopService(Intent(me, CarService::class.java))
        }

        // ---------- 권한 ----------
        header("1. 권한 (처음 한 번만)")
        permRow("다른 앱 위에 표시 — 앱 자동 실행에 꼭 필요", Settings.canDrawOverlays(me)) {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        val pm = getSystemService(PowerManager::class.java)
        permRow("배터리 사용 제한 없음 — 앱이 꺼지지 않게", pm.isIgnoringBatteryOptimizations(packageName)) {
            open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        if (Build.VERSION.SDK_INT >= 33) {
            permRow(
                "알림 표시",
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
            ) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) }
        }
        val dpm = getSystemService(DevicePolicyManager::class.java)
        permRow("기기 관리자 — 시동 꺼질 때 화면 끄기용 (선택)", dpm.isAdminActive(admin)) {
            open(
                Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
                    .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "시동이 꺼지면 화면을 끄기 위해 사용해요")
            )
        }

        // ---------- 역할 ----------
        header("2. 이 기기의 역할")
        radio(
            listOf(
                "폰 — 핫스팟 켜고, 목적지를 태블릿으로 보냄",
                "태블릿 — 폰에서 목적지를 받아 내비로 엶",
                "HUD 폰 — 다른 폰 핫스팟(와이파이)에 연결, 목적지를 받아 HUD·블랙박스 실행",
                "역할 없음 — 앱 자동 실행만",
            ),
            when (Prefs.role(me)) { Prefs.ROLE_PHONE -> 0; Prefs.ROLE_TABLET -> 1; Prefs.ROLE_HUD -> 2; else -> 3 },
        ) { idx ->
            Prefs.putInt(
                me, "role",
                when (idx) { 0 -> Prefs.ROLE_PHONE; 1 -> Prefs.ROLE_TABLET; 2 -> Prefs.ROLE_HUD; else -> Prefs.ROLE_NONE },
            )
            CarService.start(me, CarService.ACTION_REFRESH)
            root.post { build() }
        }

        // ---------- 시동 켜짐 ----------
        header("3. 시동 켜지면 실행할 앱")
        label("위에서부터 차례로 실행되고, 맨 아래 앱이 화면에 남아요. 내비는 맨 아래에 두세요.", 13f)
        val apps = Prefs.launchApps(me)
        if (apps.isEmpty()) label("아직 없어요.")
        apps.forEachIndexed { i, pkg ->
            val line = LinearLayout(me).apply { orientation = LinearLayout.HORIZONTAL }
            line.addView(
                TextView(me).apply { text = "${i + 1}. ${appLabel(pkg)}"; textSize = 16f },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f),
            )
            line.addView(button("▲") {
                if (i > 0) { Collections.swap(apps, i, i - 1); Prefs.setLaunchApps(me, apps); build() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(button("삭제") {
                apps.removeAt(i); Prefs.setLaunchApps(me, apps); build()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f))
            root.addView(line)
        }
        addButton("+ 실행할 앱 추가") {
            pickApp { pkg ->
                if (!apps.contains(pkg)) { apps.add(pkg); Prefs.setLaunchApps(me, apps) }
                build()
            }
        }
        numberField("앱 사이 간격 (초)", "launch_gap", 2)
        numberField("충전 연결 후 기다릴 시간 (초)", "on_delay", 3)
        label("어떤 충전일 때만 시동으로 볼까요? (집 충전기와 구분할 때 사용)", 15f, true)
        label("팁: 차에 연결한 상태에서 위 '현재 충전' 값을 확인하세요.", 13f)
        radio(
            listOf("모든 충전", "USB 충전만 (차량 USB 포트)", "AC 충전만 (시거잭 어댑터)", "무선 충전 제외"),
            Prefs.chargerFilter(me),
        ) { Prefs.putInt(me, "charger_filter", it) }

        // ---------- 시동 꺼짐 ----------
        header("4. 시동 꺼지면")
        numberField("전원 끊긴 뒤 기다릴 시간 (초)", "off_delay", 15)
        label("시동 걸 때 잠깐 전원이 끊기는 것은 이 시간 안에 다시 연결되면 무시돼요.", 13f)
        boolToggle("홈 화면으로 이동", "go_home", true)
        boolToggle("실행했던 앱 종료 시도", "kill_apps", true)
        label("티맵이 길안내 중이면 완전히 꺼지지 않을 수 있어요. 티맵 설정의 '백그라운드 길안내'를 끄면 도움이 돼요.", 13f)
        boolToggle("화면 끄기 (기기 관리자 권한 필요)", "screen_off", false)

        // ---------- 역할별 ----------
        when (Prefs.role(me)) {
            Prefs.ROLE_PHONE -> buildPhone()
            Prefs.ROLE_TABLET -> buildTablet()
            Prefs.ROLE_HUD -> buildHudPhone()
        }

        // ---------- HUD · 블랙박스 · 차선 ----------
        buildDrive()

        // ---------- 핫스팟 ----------
        header("핫스팟 자동 켜기/끄기 (삼성)")
        label(
            "일반 앱은 핫스팟을 직접 켤 수 없어서, 삼성 기본 앱 '모드 및 루틴'에 맡겨요.\n" +
                "① 모드 및 루틴 → 루틴 → + 추가\n" +
                "② 조건: '충전 상태' → 충전 중 (가능하면 유선)\n" +
                "③ 동작: '모바일 핫스팟' → 켜기\n" +
                "④ 저장. 충전이 끊기면 루틴이 끝나면서 핫스팟도 원래대로 꺼져요.\n" +
                "태블릿은 폰 핫스팟을 '자동 연결'로 저장해 두면 돼요.",
            14f,
        )
        addButton("모드 및 루틴 열기") {
            if (!Actions.launchApp(me, "com.samsung.android.app.routines")) {
                open(Intent(Settings.ACTION_WIRELESS_SETTINGS))
            }
        }
    }

    private fun buildDrive() {
        val me = this
        header("6. HUD · 블랙박스 · 차선이탈")
        label("폰 뒷면 카메라가 도로를 정면으로 보게 세워서 거치하세요.", 13f)
        row(
            button("HUD 화면 열기") { startActivity(Intent(me, DriveActivity::class.java)) },
            button("녹화 영상 보기") { startActivity(Intent(me, RecordingsActivity::class.java)) },
        )
        permRow("카메라 — 블랙박스·차선 인식", DriveService.granted(me, Manifest.permission.CAMERA)) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 2)
        }
        permRow("위치 — 속도·주행거리", DriveService.granted(me, Manifest.permission.ACCESS_FINE_LOCATION)) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 3)
        }
        permRow("알림 읽기 — 티맵 회전 안내를 HUD에 표시 (선택)", notifAccess()) {
            open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        boolToggle("시동 켜지면 HUD·녹화 자동 시작", "drive_on_start", false)

        label("HUD", 16f, true)
        toggle("티맵 길안내가 시작되면 HUD 자동으로 띄우기", Prefs.bool(me, "hud_on_nav", true)) { Prefs.putBool(me, "hud_on_nav", it) }
        label("알림 읽기 권한과 '다른 앱 위에 표시' 권한이 있어야 해요. 목적지를 바꾸면 다시 떠요.", 12f)
        label("글자 색상", 14f)
        radio(Prefs.HUD_COLORS, Prefs.hudColor(me)) { Prefs.putInt(me, "hud_color", it) }
        label("HUD에서 시계를 누르면 12/24시간, 주행거리를 누르면 ODO(누적) → DAY(오늘) → NOW(이번 주행)로 바뀌어요. " +
            String.format(java.util.Locale.US, "현재 ODO %.1f km", Prefs.sp(me).let { Double.fromBits(it.getLong("odo_km", 0.0.toRawBits())) }), 13f)
        addButton("ODO(누적 주행거리) 0으로 초기화") {
            AlertDialog.Builder(me)
                .setMessage("누적 주행거리를 0으로 되돌릴까요?")
                .setPositiveButton("초기화") { _, _ -> DriveState.resetOdo(me); build() }
                .setNegativeButton("취소", null)
                .show()
        }
        boolToggle("HUD 화면 최대 밝기", "hud_bright", true)
        val nav = Prefs.str(me, "last_nav_text", "")
        label(if (nav.isEmpty()) "티맵 알림에서 읽은 글자: 아직 없음 (티맵 길안내를 켜고 다시 보세요)" else "티맵 알림에서 읽은 글자: $nav", 13f)
            .setTextIsSelectable(true)
        addButton("HUD 목적지 지우기") {
            Prefs.sp(me).edit().remove("pending_text").putLong("pending_id", 0)
                .remove("last_dest_text").putLong("last_dest_id", 0).apply()
            DriveState.navText = null
            toast("지웠어요")
            build()
        }

        label("남은 거리 · 도착 시간", 16f, true)
        permRow("접근성 '카모드 티맵 정보 읽기' 켜기", accessibilityOn()) {
            open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        label(
            "티맵 화면의 '도착 69km 오후 6:49'를 읽어 HUD 목적지 밑에 보여줘요. 티맵 화면의 글자만 읽어요.\n" +
                "• 폰: 티맵이 화면에 보일 때 읽고, 그 뒤엔 달린 거리만큼 줄여 가요.\n" +
                "• 태블릿: 티맵을 띄워 두면 계속 읽어서 폰 HUD로 보내요 (태블릿에도 켜 주세요).\n" +
                "켜지지 않으면: 설정 → 애플리케이션 → 카모드 → 오른쪽 위 ⋮ → '제한된 설정 허용' 후 다시 켜세요.",
            13f,
        )
        val tm = Prefs.str(me, "last_tmap_read", "")
        label(if (tm.isEmpty()) "티맵에서 읽은 값: 아직 없음" else "티맵에서 읽은 값: $tm", 13f)

        label("제한속도 · 단속카메라", 16f, true)
        toggle("도로 제한속도 표시 (인터넷 사용)", Prefs.bool(me, "osm_limit", true)) { Prefs.putBool(me, "osm_limit", it) }
        toggle("단속카메라 알림", Prefs.bool(me, "cam_alert", true)) { Prefs.putBool(me, "cam_alert", it) }
        toggle("카메라 알림음 · 과속 경고음", Prefs.bool(me, "speed_beep", true)) { Prefs.putBool(me, "speed_beep", it) }
        val camN = SpeedLimit.cameraCount(me)
        label(
            if (camN > 0) "단속카메라 자료: ${camN}개 불러옴"
            else "단속카메라 자료: 없음 — 아래 순서로 한 번만 불러오세요.",
            14f, camN == 0,
        )
        label(
            "① '공공데이터포털 열기'를 눌러 '전국무인교통단속카메라표준데이터' 페이지에서 CSV를 내려받습니다.\n" +
                "② '단속카메라 CSV 불러오기'를 눌러 내려받은 파일을 고릅니다. (반년마다 새로 받으면 좋아요)",
            13f,
        )
        row(
            button("공공데이터포털 열기") {
                open(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.data.go.kr/data/15028200/standard.do")))
            },
            button("단속카메라 CSV 불러오기") {
                try {
                    startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                        REQ_CAMERA_CSV,
                    )
                } catch (e: Exception) {
                    toast("파일 선택 화면을 열 수 없어요")
                }
            },
        )
        label("도로 제한속도: © OpenStreetMap 기여자. 없는 도로도 많아요. 카메라 제한속도가 우선이에요.", 12f)

        label("블랙박스", 16f, true)
        toggle("블랙박스 녹화", Prefs.recEnabled(me)) { on -> Prefs.putBool(me, "rec_enabled", on); DriveService.reload(me) }
        toggle("소리도 녹음", Prefs.recAudio(me)) { on ->
            Prefs.putBool(me, "rec_audio", on)
            if (on && !DriveService.granted(me, Manifest.permission.RECORD_AUDIO)) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4)
            }
        }
        radio(listOf("FHD 1080p", "HD 720p (발열·용량 적음)"), Prefs.recQuality(me)) { Prefs.putInt(me, "rec_quality", it) }
        numberField("최대 저장 용량 (GB) — 넘으면 오래된 일반 영상부터 지움", "rec_cap_gb", 64)
        numberField("파일 하나 길이 (분, 1~5)", "seg_min", 1)
        label("충격 감지 민감도 (감지되면 앞뒤 영상을 이벤트로 보관)", 14f)
        radio(listOf("낮음 (2.0G)", "보통 (1.5G)", "높음 (1.0G)"), Prefs.int(me, "g_level", 1)) { Prefs.putInt(me, "g_level", it) }
        label("저장 위치: 녹화 목록에서 재생·공유·갤러리 저장. " + Storage.usedText(me), 13f)

        label("차선이탈 경고", 16f, true)
        toggle("차선이탈 경고", Prefs.ldwEnabled(me)) { on -> Prefs.putBool(me, "ldw_enabled", on); DriveService.reload(me) }
        numberField("이 속도 이상일 때만 경고 (km/h)", "ldw_speed", 60)
        radio(listOf("둔감", "보통", "민감"), Prefs.int(me, "ldw_level", 1)) { Prefs.putInt(me, "ldw_level", it) }
        toggle("깜빡이 소리가 들리면 경고 안 함 (마이크 사용)", Prefs.turnDetect(me)) { on ->
            Prefs.putBool(me, "turn_detect", on)
            if (on && !DriveService.granted(me, Manifest.permission.RECORD_AUDIO)) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 5)
            }
            DriveService.reload(me)
        }
        if (Prefs.turnDetect(me)) {
            label("깜빡이 소리 감도", 14f)
            radio(listOf("낮음 (시끄러운 차)", "보통", "높음 (소리가 작은 차)"), Prefs.turnSens(me)) {
                Prefs.putInt(me, "turn_sens", it)
                DriveService.reload(me)
            }
            label(
                "깜빡이 '딸깍' 소리가 일정하게 반복되면 차선경고를 멈추고, HUD 오른쪽 위에 초록 ◀ ▶가 깜빡여요. " +
                    "소리가 그친 뒤 2.5초 동안도 경고하지 않아요. 음악이 크거나 블랙박스 '소리도 녹음'을 켜면 잘 못 들을 수 있어요.",
                13f,
            )
        }
        numberField("중앙 보정 (%, − 왼쪽 / + 오른쪽)", "ldw_center", 0, signed = true)
        label(
            "HUD 화면을 누르고 '카메라 보기'를 켜면 인식 중인 영상이 왼쪽에 보여요. 똑바로 달릴 때 노란 중앙선이 " +
                "두 초록 차선 가운데 오도록 중앙 보정을 맞추세요. 방향지시등 신호는 알 수 없어서 차로를 바꿀 때도 울릴 수 있어요. " +
                "보조 기능일 뿐이니 의지하지 마세요.",
            13f,
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAMERA_CSV || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        toast("단속카메라 자료를 불러오는 중…")
        Thread {
            val msg = try {
                "단속카메라 ${SpeedLimit.importCsv(this, uri)}개를 불러왔어요"
            } catch (e: Exception) {
                e.message ?: "불러오지 못했어요"
            }
            runOnUiThread {
                toast(msg)
                build()
            }
        }.start()
    }

    private fun accessibilityOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: return false
        return s.contains(packageName)
    }

    private fun notifAccess(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return s.contains(packageName)
    }

    private fun buildPhone() {
        val me = this
        header("5. 목적지 보내기 (폰)")
        label(
            "티맵(또는 카카오맵·네이버지도)에서 장소 → 공유 → '태블릿으로 목적지 보내기'를 누르면 " +
                "차 안의 태블릿이 받아서 내비를 열어요. 보낸 목적지는 10분 동안 유효해요.",
            14f,
        )
        val sp = Prefs.sp(me)
        val id = sp.getLong("pending_id", 0)
        val txt = sp.getString("pending_text", "") ?: ""
        if (id > 0) {
            label("마지막으로 보낸 내용 (${time(id)}):", 14f, true)
            label(txt, 13f).setTextIsSelectable(true)
        }
        toggle("티맵에서 목적지를 정하거나 바꾸면 태블릿으로 자동 전달", Prefs.bool(me, "fwd_nav_dest", true)) {
            Prefs.putBool(me, "fwd_nav_dest", it)
        }
        label("알림 읽기 권한이 필요해요. 공유로 보낸 목적지(좌표 포함)가 더 정확해서, 공유 후 2분 안에는 자동 전달이 덮어쓰지 않아요.", 12f)
        addButton("테스트 목적지 보내기 (서울역)") {
            Relay.setPending(me, "서울역\n서울 용산구 한강대로 405\n37.5547, 126.9707")
            CarService.start(me, CarService.ACTION_REFRESH)
            toast("보냈어요. 태블릿이 차량 모드면 곧 열려요.")
            build()
        }
    }

    private fun buildHudPhone() {
        val me = this
        header("5. HUD 폰 (목적지 받기)")
        label(
            "티맵을 쓰는 폰(역할: 폰)의 핫스팟에 이 폰을 와이파이로 연결해 두세요. 3초마다 그 폰에 물어봐서\n" +
                "• 공유한 목적지나 티맵 길안내 목적지가 새로 생기면 HUD를 띄우고 목적지를 보여줘요.\n" +
                "• 남은 거리·도착 시간도 받아서 보여줘요 (그 폰이나 태블릿이 티맵 화면을 읽고 있을 때).",
            14f,
        )
        addButton("티맵 폰 연결 확인") {
            Thread {
                val r = Relay.poll(me)
                Relay.pollNav(me)
                runOnUiThread {
                    val msg = if (!r.ok) (r.error ?: "연결 실패") else
                        "연결됨 (${r.host})\n목적지: ${DriveState.navText ?: "없음"}\n남은 거리: ${NavInfo.text() ?: "정보 없음"}"
                    AlertDialog.Builder(me).setMessage(msg).setPositiveButton("확인", null).show()
                }
            }.start()
        }
        textField("티맵 폰 주소 직접 입력 (보통 비워 두세요 — 자동)", "phone_ip", "", "예: 192.168.43.1")
        label("티맵 폰(역할: 폰)에도 카모드 최신 버전이 설치돼 있고, 알림 읽기 권한이 켜져 있어야 목적지를 받을 수 있어요.", 13f)
    }

    private fun buildTablet() {
        val me = this
        header("5. 목적지 받기 (태블릿)")
        label("차량 모드일 때 3초마다 폰에 새 목적지가 있는지 확인해요.", 14f)
        addButton("폰 연결 확인") {
            Thread {
                val r = Relay.poll(me)
                runOnUiThread {
                    val msg = when {
                        !r.ok -> r.error ?: "연결 실패"
                        r.text != null -> "연결됨 (${r.host})\n대기 중인 목적지: ${Relay.parse(r.text).name}"
                        else -> "연결됨 (${r.host})\n대기 중인 목적지 없음"
                    }
                    AlertDialog.Builder(me).setMessage(msg).setPositiveButton("확인", null).show()
                }
            }.start()
        }
        textField("폰 주소 직접 입력 (보통 비워 두세요 — 자동)", "phone_ip", "", "예: 192.168.43.1")

        label("내비 앱: " + appLabel(Prefs.navPkg(me)), 15f, true)
        addButton("내비 앱 바꾸기") { pickApp { Prefs.putStr(me, "nav_pkg", it); build() } }

        label("목적지 여는 방식", 15f, true)
        radio(
            listOf(
                "자동 (좌표 → 경로, 링크 → 링크, 그 외 → 검색)",
                "공유 링크 그대로 열기",
                "URL 스킴만 사용 (아래 주소 형식)",
                "장소명 복사 후 내비만 실행 (직접 붙여넣기)",
            ),
            Prefs.openMode(me),
        ) { Prefs.putInt(me, "open_mode", it) }
        label("티맵에 목적지가 안 들어가면: 경로 형식 찾기", 15f, true)
        label(
            "티맵 버전마다 목적지를 받는 형식이 달라요. 아래 번호를 하나씩 골라 '서울역으로 시험'을 눌러 보고, " +
                "티맵 도착지에 서울역이 들어가는 번호로 두세요.",
            13f,
        )
        val cands = Prefs.ROUTE_CANDIDATES
        val curTpl = Prefs.routeTpl(me)
        radio(cands.mapIndexed { i, t -> "${i + 1}번  " + t.substringBefore("?") + "?" + t.substringAfter("?").take(28) + "…" }, cands.indexOf(curTpl)) {
            Prefs.putStr(me, "route_tpl", cands[it])
            root.post { build() }
        }
        addButton("서울역으로 시험 (지금 고른 번호)") {
            val d = Relay.Dest("서울역", "서울 용산구 한강대로 405", null, 37.5547, 126.9707)
            if (!Relay.openUri(me, Relay.fill(Prefs.routeTpl(me), d))) toast("이 형식은 티맵이 열지 못해요. 다른 번호를 골라 보세요.")
        }
        label("직접 입력 ({name} {address} {lat} {lng} 사용 가능)", 13f)
        textField("경로 안내 주소 형식 (좌표 있을 때)", "route_tpl", Prefs.DEF_ROUTE, Prefs.DEF_ROUTE)
        label("이름만 온 목적지(폰 티맵에서 바꾼 목적지) 형식 찾기", 15f, true)
        label("폰 티맵에서 목적지를 바꾸면 주소나 장소 이름만 와요. 아래 번호를 골라 '이름으로 시험'을 눌러, 티맵이 그 장소를 찾는 번호로 두세요.", 13f)
        val sc = Prefs.SEARCH_CANDIDATES
        radio(sc.mapIndexed { i, t -> "${i + 1}번  $t" }, sc.indexOf(Prefs.searchTpl(me))) {
            Prefs.putStr(me, "search_tpl", sc[it])
            root.post { build() }
        }
        addButton("'서울역' 이름으로 시험 (지금 고른 번호)") {
            val d = Relay.Dest("서울역", null, null, null, null)
            if (!Relay.openUri(me, Relay.fill(Prefs.searchTpl(me), d))) toast("이 형식은 티맵이 열지 못해요. 다른 번호를 골라 보세요.")
        }
        textField("검색 주소 형식 직접 입력 (좌표 없을 때)", "search_tpl", Prefs.DEF_SEARCH, Prefs.DEF_SEARCH)

        val last = Prefs.sp(me).getString("last_dest_text", null)
        if (last != null) {
            label("마지막으로 받은 내용:", 14f, true)
            label(last, 13f).setTextIsSelectable(true)
        }

        label("테스트 (폰에서 공유한 글을 붙여넣어 볼 수도 있어요)", 15f, true)
        val test = EditText(me).apply {
            setText("서울역\n서울 용산구 한강대로 405\n37.5547, 126.9707")
            minLines = 3
        }
        root.addView(test)
        addButton("이 태블릿에서 열어보기") {
            val raw = test.text.toString()
            val d = Relay.parse(raw)
            toast("인식: ${d.name} / 좌표 ${d.lat ?: "-"}, ${d.lng ?: "-"}")
            Relay.openDestination(me, raw)
        }
    }

    // ---------- 작은 도우미들 ----------

    private fun px(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun header(t: String) {
        root.addView(TextView(this).apply {
            text = t
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, px(24), 0, px(6))
        })
    }

    private fun label(t: String, size: Float = 15f, bold: Boolean = false): TextView {
        val v = TextView(this).apply {
            text = t
            textSize = size
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, px(4), 0, px(4))
        }
        root.addView(v)
        return v
    }

    private fun button(t: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = t
            isAllCaps = false
            textSize = 15f
            setOnClickListener { onClick() }
        }

    private fun addButton(t: String, onClick: () -> Unit) {
        root.addView(button(t, onClick))
    }

    private fun row(vararg views: View) {
        val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        views.forEach { l.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
        root.addView(l)
    }

    private fun toggle(t: String, value: Boolean, onChange: (Boolean) -> Unit) {
        root.addView(Switch(this).apply {
            text = t
            textSize = 16f
            isChecked = value
            setPadding(0, px(10), 0, px(10))
            setOnCheckedChangeListener { _, on -> onChange(on) }
        })
    }

    private fun boolToggle(t: String, key: String, def: Boolean) =
        toggle(t, Prefs.bool(this, key, def)) { Prefs.putBool(this, key, it) }

    private fun permRow(t: String, granted: Boolean, request: () -> Unit) {
        if (granted) {
            label("✅ $t", 15f)
        } else {
            label("❌ $t", 15f, true)
            addButton("허용하러 가기") { request() }
        }
    }

    private fun radio(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        val g = RadioGroup(this)
        val ids = options.map { View.generateViewId() }
        options.forEachIndexed { i, o ->
            g.addView(RadioButton(this).apply { id = ids[i]; text = o; textSize = 15f })
        }
        if (selected in ids.indices) g.check(ids[selected])
        g.setOnCheckedChangeListener { _, checked ->
            val idx = ids.indexOf(checked)
            if (idx >= 0) onSelect(idx)
        }
        root.addView(g)
    }

    private fun numberField(title: String, key: String, def: Int, signed: Boolean = false) {
        label(title)
        root.addView(EditText(this).apply {
            inputType = if (signed) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED else InputType.TYPE_CLASS_NUMBER
            setText(Prefs.int(this@MainActivity, key, def).toString())
            addTextChangedListener(watcher { s -> s.toIntOrNull()?.let { Prefs.putInt(this@MainActivity, key, it) } })
        })
    }

    private fun textField(title: String, key: String, def: String, hintText: String) {
        label(title, 14f)
        root.addView(EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            hint = hintText
            setText(Prefs.str(this@MainActivity, key, def))
            textSize = 13f
            addTextChangedListener(watcher { s -> Prefs.putStr(this@MainActivity, key, s.trim()) })
        })
    }

    private fun watcher(f: (String) -> Unit) = object : TextWatcher {
        override fun afterTextChanged(s: Editable?) = f(s?.toString() ?: "")
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
    }

    private fun pickApp(onPick: (String) -> Unit) {
        val pm = packageManager
        @Suppress("DEPRECATION")
        val list = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
        val apps = list
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }
            .filter { it.first != packageName }
            .sortedBy { it.second }
        AlertDialog.Builder(this)
            .setTitle("앱 선택")
            .setItems(apps.map { it.second }.toTypedArray()) { _, i -> onPick(apps[i].first) }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun appLabel(pkg: String): String = try {
        @Suppress("DEPRECATION")
        val info = packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(info).toString()
    } catch (e: Exception) {
        "$pkg (설치 안 됨)"
    }

    private fun open(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { toast("이 기기에서는 해당 설정 화면을 열 수 없어요") }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun time(ms: Long) = SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(Date(ms))
}
