package com.carmode.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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

/**
 * 설정 화면. 어두운 카드형이며, 이 기기의 역할에 필요한 항목만 보여줍니다.
 * 세부 조정은 맨 아래 '고급 설정 보기'를 켜야 나타납니다.
 */
class MainActivity : Activity() {

    companion object {
        private const val REQ_CAMERA_CSV = 20
        private const val BG = 0xFF0B0B0B.toInt()
        private const val CARD = 0xFF171717.toInt()
        private const val LINE = 0xFF2C2C2C.toInt()
        private const val TEXT = 0xFFEDEDED.toInt()
        private const val SUB = 0xFF9A9A9A.toInt()
        private const val ACCENT = 0xFFFFB000.toInt()
        private const val GOOD = 0xFF3DDC84.toInt()
        private const val BAD = 0xFFFF5A4F.toInt()
    }

    private lateinit var page: LinearLayout
    private lateinit var cur: LinearLayout
    private val admin by lazy { ComponentName(this, AdminReceiver::class.java) }
    private var latest: Updater.Release? = null
    private var updateLine: TextView? = null
    private var downloading = false

    private val adv get() = Prefs.bool(this, "show_adv", false)
    private val role get() = Prefs.role(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Prefs.enabled(this)) CarService.start(this)
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(40))
        }
        cur = page
        setContentView(ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
            addView(page)
        })
        handleOpen(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpen(intent)
    }

    /** 바로가기·자동 시험용: open=hud / rec 이면 해당 화면을 바로 엶 */
    private fun handleOpen(i: Intent?) {
        if (i?.getBooleanExtra("demo_cars", false) == true) {
            DriveState.demoCars = true
            DriveState.showPreview = true
            DriveState.navText = "서울역"
            DriveState.navInfo = "남은 32.0km · 오전 5:48 도착"
            DriveState.navTime = System.currentTimeMillis()
            DriveState.vehicles = listOf(
                Vehicle(0, 22f, 0.2f, "car", 0.44f, 0.50f, 0.56f, 0.60f),
                Vehicle(0, 48f, -0.1f, "truck", 0.47f, 0.45f, 0.53f, 0.52f),
                Vehicle(-1, 14f, -3.4f, "car", 0.08f, 0.52f, 0.26f, 0.68f),
                Vehicle(1, 30f, 3.6f, "bus", 0.66f, 0.42f, 0.76f, 0.58f),
            )
        }
        when (i?.getStringExtra("open")) {
            "hud" -> startActivity(Intent(this, DriveActivity::class.java))
            "rec" -> startActivity(Intent(this, RecordingsActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        build()
        checkUpdate(auto = true)
    }

    // =====================================================================
    //  화면 구성
    // =====================================================================

    private fun build() {
        page.removeAllViews()
        cur = page
        topBar()
        statusCard()
        checklistCard()
        roleCard()
        when (role) {
            Prefs.ROLE_PHONE -> sendCard()
            Prefs.ROLE_TABLET -> receiveCard()
            Prefs.ROLE_HUD -> hudPhoneCard()
        }
        startCard()
        stopCard()
        val hudRole = role != Prefs.ROLE_TABLET
        if (hudRole || adv) {
            hudCard()
            limitCard()
            blackboxCard()
            laneCard()
        }
        if (role == Prefs.ROLE_PHONE || role == Prefs.ROLE_TABLET) remainCard()
        if (role == Prefs.ROLE_PHONE || role == Prefs.ROLE_NONE) hotspotCard()
        updateCard()
        cur = page
        toggleRow("고급 설정 보기", "시간·감도·주소 형식 등 세부 조정", adv) {
            Prefs.putBool(this, "show_adv", it)
            page.post { build() }
        }
    }

    private fun topBar() {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(10))
        }
        bar.addView(TextView(this).apply {
            text = "카모드"
            setTextColor(ACCENT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
        })
        bar.addView(TextView(this).apply {
            text = "  v" + Updater.currentName(this@MainActivity)
            setTextColor(SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(chip(roleName(role), ACCENT))
        page.addView(bar)
    }

    private fun roleName(r: Int) = when (r) {
        Prefs.ROLE_PHONE -> "폰"
        Prefs.ROLE_TABLET -> "태블릿"
        Prefs.ROLE_HUD -> "HUD 폰"
        else -> "역할 없음"
    }

    private fun statusCard() {
        val car = Prefs.carMode(this)
        card(if (car) "차량 모드 켜짐" else "시동 감지 대기 중", "충전 연결 = 시동 켜짐 · 지금 충전: " + CarService.plugName(CarService.plugType(this)))
        pillRow(
            pill("HUD 열기", Style.FILLED) { startActivity(Intent(this, DriveActivity::class.java)) },
            pill("시동 켜짐 시험") {
                CarService.start(this, CarService.ACTION_START_CAR)
                page.postDelayed({ build() }, 800)
            },
            pill("시동 꺼짐 시험") {
                CarService.start(this, CarService.ACTION_STOP_CAR)
                page.postDelayed({ build() }, 800)
            },
        )
        toggleRow("충전 연결/해제로 자동 실행", null, Prefs.enabled(this)) { on ->
            Prefs.putBool(this, "enabled", on)
            if (on) CarService.start(this) else stopService(Intent(this, CarService::class.java))
        }
    }

    // ---------- 권한 체크리스트 ----------

    private class Perm(val name: String, val why: String, val ok: Boolean, val required: Boolean, val fix: () -> Unit)

    private fun perms(): List<Perm> {
        val l = ArrayList<Perm>()
        val hudRole = role != Prefs.ROLE_TABLET
        val pm = getSystemService(PowerManager::class.java)
        l += Perm("다른 앱 위에 표시", "시동 켤 때 앱·HUD를 자동으로 띄움", Settings.canDrawOverlays(this), true) {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        l += Perm("배터리 사용 제한 없음", "앱이 중간에 꺼지지 않게", pm.isIgnoringBatteryOptimizations(packageName), true) {
            open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        if (Build.VERSION.SDK_INT >= 33) {
            l += Perm("알림 표시", "실행 중 표시", granted(Manifest.permission.POST_NOTIFICATIONS), true) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
        }
        l += Perm(
            "알림 읽기", "티맵 목적지 읽기 · HUD 자동 실행 · 태블릿 자동 전달",
            notifAccess(), role == Prefs.ROLE_PHONE,
        ) { open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        if (hudRole) {
            l += Perm("위치", "속도·주행거리·제한속도", granted(Manifest.permission.ACCESS_FINE_LOCATION), true) {
                requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 3)
            }
            l += Perm(
                "카메라", "블랙박스·차선 인식", granted(Manifest.permission.CAMERA),
                Prefs.recEnabled(this) || Prefs.ldwEnabled(this),
            ) { requestPermissions(arrayOf(Manifest.permission.CAMERA), 2) }
            l += Perm(
                "마이크", "깜빡이 소리 감지 · 녹음", granted(Manifest.permission.RECORD_AUDIO),
                Prefs.recAudio(this) || (Prefs.ldwEnabled(this) && Prefs.turnDetect(this)),
            ) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4) }
        }
        if (role == Prefs.ROLE_PHONE || role == Prefs.ROLE_TABLET) {
            l += Perm("접근성 (티맵 정보 읽기)", "남은 거리·도착 시간", accessibilityOn(), false) {
                open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        val dpm = getSystemService(DevicePolicyManager::class.java)
        l += Perm("기기 관리자", "시동 꺼질 때 화면 끄기", dpm.isAdminActive(admin), Prefs.screenOff(this)) {
            open(
                Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
                    .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "시동이 꺼지면 화면을 끄기 위해 사용해요")
            )
        }
        return l
    }

    private fun checklistCard() {
        val ps = perms()
        val missingReq = ps.filter { it.required && !it.ok }
        val missingOpt = ps.filter { !it.required && !it.ok }
        card(
            if (missingReq.isEmpty()) "권한 준비 완료" else "권한 ${missingReq.size}개 필요",
            if (missingReq.isEmpty()) "이 역할에 꼭 필요한 권한이 모두 허용됐어요" else "아래 '허용'을 눌러 하나씩 켜 주세요",
            if (missingReq.isEmpty()) GOOD else BAD,
        )
        for (p in missingReq) permLine(p, BAD)
        for (p in missingOpt) permLine(p, SUB)
        val ok = ps.filter { it.ok }.joinToString(" · ") { it.name }
        if (ok.isNotEmpty()) sub("✓ $ok")
        if (missingOpt.any { it.name.startsWith("접근성") }) {
            sub("접근성이 안 켜지면: 설정 → 애플리케이션 → 카모드 → 오른쪽 위 ⋮ → '제한된 설정 허용' 후 다시 켜세요.")
        }
    }

    private fun permLine(p: Perm, color: Int) {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = (if (p.required) "● " else "○ ") + p.name
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
        })
        texts.addView(TextView(this).apply {
            text = p.why + if (p.required) "" else " (선택)"
            setTextColor(SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })
        line.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(pill("허용", if (p.required) Style.FILLED else Style.OUTLINE) { p.fix() })
        cur.addView(line)
    }

    // ---------- 역할 ----------

    private fun roleCard() {
        card("이 기기의 역할", "역할에 맞는 항목만 아래에 보여요")
        radio(
            listOf(
                "폰 — 핫스팟·티맵, 목적지를 태블릿·HUD 폰으로 보냄",
                "태블릿 — 폰에서 목적지를 받아 티맵으로 엶",
                "HUD 폰 — 폰 핫스팟에 연결, 목적지를 받아 HUD·블랙박스",
                "역할 없음 — 시동 연동 앱 실행만",
            ),
            when (role) { Prefs.ROLE_PHONE -> 0; Prefs.ROLE_TABLET -> 1; Prefs.ROLE_HUD -> 2; else -> 3 },
        ) { idx ->
            Prefs.putInt(this, "role", when (idx) { 0 -> Prefs.ROLE_PHONE; 1 -> Prefs.ROLE_TABLET; 2 -> Prefs.ROLE_HUD; else -> Prefs.ROLE_NONE })
            CarService.start(this, CarService.ACTION_REFRESH)
            page.post { build() }
        }
    }

    private fun sendCard() {
        card("목적지 보내기", "티맵에서 정한 목적지를 태블릿·HUD 폰으로 자동 전달")
        toggleRow("티맵 목적지 자동 전달", "티맵에서 목적지를 정하거나 바꾸면 보냄 (알림 읽기 필요)", Prefs.bool(this, "fwd_nav_dest", true)) {
            Prefs.putBool(this, "fwd_nav_dest", it)
        }
        sub("티맵 장소 → 공유 → '태블릿으로 목적지 보내기'로 보내면 좌표까지 가서 더 정확해요.")
        val sp = Prefs.sp(this)
        val id = sp.getLong("pending_id", 0)
        val txt = sp.getString("pending_text", "") ?: ""
        if (id > 0 && txt.isNotEmpty()) info("마지막으로 보낸 목적지 (${time(id)})", Relay.parse(txt).name)
        pillRow(pill("서울역 보내기 시험") {
            Relay.setPending(this, "서울역\n서울 용산구 한강대로 405\n37.5547, 126.9707")
            CarService.start(this, CarService.ACTION_REFRESH)
            toast("보냈어요. 연결된 태블릿·HUD 폰이 곧 받아요.")
            build()
        })
    }

    private fun receiveCard() {
        card("목적지 받기", "폰 핫스팟에 연결돼 있으면 3초마다 새 목적지를 받아 티맵으로 엶")
        pillRow(pill("폰의 지금 목적지 다시 받기", Style.FILLED) {
            toast("폰에 물어보는 중…")
            Thread {
                val r = Relay.poll(this)
                runOnUiThread {
                    when {
                        !r.ok -> toast(r.error ?: "연결 실패")
                        r.text == null -> toast("폰에 보낼 목적지가 없어요 (길안내 중이 아니거나 10분 지남)")
                        else -> { Relay.handleIncoming(this, r.id, r.text, force = true); build() }
                    }
                }
            }.start()
        })
        sub("태블릿이 늦게 켜져도 폰 티맵이 길안내 중이면 자동으로 지금 목적지를 받아요.")
        pillRow(
            pill("폰 연결 확인") { checkConnection(false) },
            pill("내비: " + appLabel(Prefs.navPkg(this))) { pickApp { Prefs.putStr(this, "nav_pkg", it); build() } },
        )
        val last = Prefs.sp(this).getString("last_dest_text", null)
        if (last != null) info("마지막으로 받은 목적지", Relay.parse(last).name)

        section("티맵에 목적지가 안 들어가면")
        sub("티맵 버전마다 받는 형식이 달라요. 번호를 골라 시험하고, 도착지에 서울역이 들어가는 번호로 두세요.")
        val cands = Prefs.ROUTE_CANDIDATES
        chips(cands.indices.map { "${it + 1}" }, cands.indexOf(Prefs.routeTpl(this))) { Prefs.putStr(this, "route_tpl", cands[it]) }
        pillRow(pill("좌표로 시험 (서울역)") {
            val d = Relay.Dest("서울역", "서울 용산구 한강대로 405", null, 37.5547, 126.9707)
            if (!Relay.openUri(this, Relay.fill(Prefs.routeTpl(this), d))) toast("이 형식은 열리지 않아요. 다른 번호를 골라 보세요.")
        })
        sub("이름만 온 목적지(폰 티맵에서 바꾼 것)용 형식")
        val sc = Prefs.SEARCH_CANDIDATES
        chips(sc.indices.map { "${it + 1}" }, sc.indexOf(Prefs.searchTpl(this))) { Prefs.putStr(this, "search_tpl", sc[it]) }
        pillRow(pill("이름으로 시험 (서울역)") {
            val d = Relay.Dest("서울역", null, null, null, null)
            if (!Relay.openUri(this, Relay.fill(Prefs.searchTpl(this), d))) toast("이 형식은 열리지 않아요. 다른 번호를 골라 보세요.")
        })

        if (adv) {
            section("고급")
            sub("목적지 여는 방식")
            radio(
                listOf("자동 (좌표 → 경로, 링크 → 링크, 그 외 → 검색)", "공유 링크 그대로", "주소 형식만", "장소명 복사 후 내비만 실행"),
                Prefs.openMode(this),
            ) { Prefs.putInt(this, "open_mode", it) }
            textField("경로 형식 직접 입력 ({name} {address} {lat} {lng})", "route_tpl", Prefs.DEF_ROUTE, Prefs.DEF_ROUTE)
            textField("검색 형식 직접 입력", "search_tpl", Prefs.DEF_SEARCH, Prefs.DEF_SEARCH)
            textField("폰 주소 직접 입력 (보통 비워 둠)", "phone_ip", "", "예: 192.168.43.1")
        }
    }

    private fun hudPhoneCard() {
        card("HUD 폰", "티맵 폰(역할: 폰)의 핫스팟에 와이파이로 연결해 두세요")
        sub("새 목적지가 생기면 HUD를 띄우고 목적지·남은 거리를 보여줘요. 티맵 폰에도 카모드 최신 버전과 알림 읽기 권한이 필요해요.")
        pillRow(pill("티맵 폰 연결 확인", Style.FILLED) { checkConnection(true) })
        if (adv) textField("티맵 폰 주소 직접 입력 (보통 비워 둠)", "phone_ip", "", "예: 192.168.43.1")
    }

    private fun checkConnection(nav: Boolean) {
        toast("확인 중…")
        Thread {
            val r = Relay.poll(this)
            if (nav) Relay.pollNav(this)
            runOnUiThread {
                val msg = when {
                    !r.ok -> r.error ?: "연결 실패"
                    nav -> "연결됨 (${r.host})\n목적지: ${DriveState.navText ?: "없음"}\n남은 거리: ${NavInfo.text() ?: "정보 없음"}"
                    r.text != null -> "연결됨 (${r.host})\n대기 중인 목적지: ${Relay.parse(r.text).name}"
                    else -> "연결됨 (${r.host})\n대기 중인 목적지 없음"
                }
                AlertDialog.Builder(this).setMessage(msg).setPositiveButton("확인", null).show()
            }
        }.start()
    }

    // ---------- 시동 ----------

    private fun startCard() {
        card("시동 켜지면", "위에서부터 차례로 실행, 맨 아래 앱이 화면에 남아요")
        val apps = Prefs.launchApps(this)
        if (apps.isEmpty()) sub("실행할 앱이 없어요")
        apps.forEachIndexed { i, pkg ->
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            line.addView(TextView(this).apply {
                text = "${i + 1}.  ${appLabel(pkg)}"
                setTextColor(TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(pill("▲") { if (i > 0) { Collections.swap(apps, i, i - 1); Prefs.setLaunchApps(this, apps); build() } })
            line.addView(pill("✕") { apps.removeAt(i); Prefs.setLaunchApps(this, apps); build() })
            cur.addView(line)
        }
        pillRow(pill("+ 앱 추가") {
            pickApp { pkg ->
                if (!apps.contains(pkg)) { apps.add(pkg); Prefs.setLaunchApps(this, apps) }
                build()
            }
        })
        if (role != Prefs.ROLE_TABLET) {
            toggleRow("HUD·블랙박스 자동 시작", "시동 켜면 마지막에 HUD를 띄움", Prefs.driveOnStart(this)) { Prefs.putBool(this, "drive_on_start", it) }
        }
        if (adv) {
            numberField("앱 사이 간격 (초)", "launch_gap", 2)
            numberField("충전 연결 후 기다릴 시간 (초)", "on_delay", 3)
            sub("어떤 충전일 때만 시동으로 볼까요? (집 충전기와 구분)")
            chips(listOf("모두", "USB만", "AC만", "무선 제외"), Prefs.chargerFilter(this)) { Prefs.putInt(this, "charger_filter", it) }
        }
    }

    private fun stopCard() {
        card("시동 꺼지면", null)
        toggleRow("홈 화면으로", null, Prefs.goHome(this)) { Prefs.putBool(this, "go_home", it) }
        toggleRow("실행했던 앱 종료 시도", "길안내 중인 티맵은 안 꺼질 수 있어요", Prefs.killApps(this)) { Prefs.putBool(this, "kill_apps", it) }
        toggleRow("화면 끄기", "기기 관리자 권한 필요", Prefs.screenOff(this)) { Prefs.putBool(this, "screen_off", it); page.post { build() } }
        if (adv) numberField("전원 끊긴 뒤 기다릴 시간 (초)", "off_delay", 15)
    }

    // ---------- HUD ----------

    private fun hudCard() {
        card("HUD", "시계·주행거리를 누르면 표시가 바뀌어요")
        pillRow(
            pill("HUD 열기", Style.FILLED) { startActivity(Intent(this, DriveActivity::class.java)) },
            pill("녹화 영상") { startActivity(Intent(this, RecordingsActivity::class.java)) },
        )
        toggleRow("티맵 길안내 시작하면 HUD 띄우기", null, Prefs.bool(this, "hud_on_nav", true)) { Prefs.putBool(this, "hud_on_nav", it) }
        toggleRow("HUD 최대 밝기", null, Prefs.hudBright(this)) { Prefs.putBool(this, "hud_bright", it) }
        sub("글자 색상")
        colorChips()
        val odo = Double.fromBits(Prefs.sp(this).getLong("odo_km", 0.0.toRawBits()))
        info("누적 주행거리 (ODO)", String.format(Locale.US, "%.1f km", odo))
        pillRow(pill("HUD 목적지 지우기") {
            Prefs.sp(this).edit().remove("pending_text").putLong("pending_id", 0)
                .remove("last_dest_text").putLong("last_dest_id", 0).apply()
            DriveState.navText = null
            NavInfo.clear()
            toast("지웠어요")
            build()
        })
        if (adv) {
            pillRow(pill("ODO 0으로", Style.DANGER) {
                AlertDialog.Builder(this).setMessage("누적 주행거리를 0으로 되돌릴까요?")
                    .setPositiveButton("초기화") { _, _ -> DriveState.resetOdo(this); build() }
                    .setNegativeButton("취소", null).show()
            })
            val nav = Prefs.str(this, "last_nav_text", "")
            info("티맵 알림에서 읽은 글자", nav.ifEmpty { "아직 없음" })
        }
    }

    private fun colorChips() {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(8))
        }
        val sel = Prefs.hudColor(this)
        HudView.PALETTE.forEachIndexed { i, col ->
            val v = TextView(this).apply {
                text = Prefs.HUD_COLORS[i]
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
                setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
                setTextColor(if (i == sel) Color.BLACK else col)
                background = round(if (i == sel) col else Color.TRANSPARENT, col, 18)
                isClickable = true
                setOnClickListener { Prefs.putInt(this@MainActivity, "hud_color", i); build() }
            }
            val lp = LinearLayout.LayoutParams(0, dp(36), 1f)
            lp.setMargins(dp(3), 0, dp(3), 0)
            row.addView(v, lp)
        }
        cur.addView(row)
    }

    private fun remainCard() {
        card("남은 거리 · 도착 시간", "티맵 화면의 '도착 69km 오후 6:49'를 읽어 HUD에 표시 (접근성)")
        sub(
            if (role == Prefs.ROLE_TABLET) "티맵을 띄워 두면 계속 읽어서 폰으로 보내요."
            else "티맵이 화면에 보일 때 읽고, 그 뒤엔 달린 거리만큼 줄여 가요. 태블릿 값이 오면 그걸 우선해요."
        )
        info("티맵에서 읽은 값", Prefs.str(this, "last_tmap_read", "").ifEmpty { "아직 없음" })
        if (!accessibilityOn()) pillRow(pill("접근성 켜러 가기", Style.FILLED) { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
    }

    private fun limitCard() {
        card("제한속도 · 단속카메라", null)
        toggleRow("도로 제한속도 표시", "오픈스트리트맵 (인터넷 사용)", Prefs.bool(this, "osm_limit", true)) { Prefs.putBool(this, "osm_limit", it) }
        toggleRow("단속카메라 알림", null, Prefs.bool(this, "cam_alert", true)) { Prefs.putBool(this, "cam_alert", it) }
        toggleRow("알림음 · 과속 경고음", null, Prefs.bool(this, "speed_beep", true)) { Prefs.putBool(this, "speed_beep", it) }
        val n = SpeedLimit.cameraCount(this)
        info("단속카메라 자료", if (n > 0) "${n}개" else "없음 — 한 번만 불러오세요")
        if (n == 0 || adv) {
            sub("① 공공데이터포털에서 '전국무인교통단속카메라표준데이터' CSV를 받고 ② 불러오기를 눌러 그 파일을 고르세요.")
            pillRow(
                pill("공공데이터포털") { open(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.data.go.kr/data/15028200/standard.do"))) },
                pill("CSV 불러오기", Style.FILLED) {
                    try {
                        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_CAMERA_CSV)
                    } catch (e: Exception) {
                        toast("파일 선택 화면을 열 수 없어요")
                    }
                },
            )
        }
        sub("도로 제한속도 © OpenStreetMap 기여자")
    }

    private fun blackboxCard() {
        card("블랙박스", Storage.usedText(this))
        toggleRow("녹화", null, Prefs.recEnabled(this)) { Prefs.putBool(this, "rec_enabled", it); DriveService.reload(this); page.post { build() } }
        toggleRow("소리도 녹음", "깜빡이 감지와 같이 쓰면 감지가 약해질 수 있어요", Prefs.recAudio(this)) {
            Prefs.putBool(this, "rec_audio", it)
            if (it && !granted(Manifest.permission.RECORD_AUDIO)) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4)
        }
        sub("화질")
        chips(listOf("FHD 1080p", "HD 720p (덜 뜨거움)"), Prefs.recQuality(this)) { Prefs.putInt(this, "rec_quality", it) }
        if (adv) {
            numberField("최대 저장 용량 (GB)", "rec_cap_gb", 64)
            numberField("파일 하나 길이 (분, 1~5)", "seg_min", 1)
            sub("충격 감지 민감도")
            chips(listOf("낮음 2.0G", "보통 1.5G", "높음 1.0G"), Prefs.int(this, "g_level", 1)) { Prefs.putInt(this, "g_level", it) }
        }
    }

    private fun laneCard() {
        card("차선이탈 경고", "보조 기능이에요. 비·밤·흐린 차선에선 약해요")
        toggleRow("차선이탈 경고", null, Prefs.ldwEnabled(this)) { Prefs.putBool(this, "ldw_enabled", it); DriveService.reload(this); page.post { build() } }
        toggleRow("앞차 인식 표시", "앞차·옆 차로 차를 HUD 차선 그림에 표시 (기기 안에서 처리)", Prefs.bool(this, "car_detect", true)) {
            Prefs.putBool(this, "car_detect", it)
        }
        toggleRow("전방 추돌 경고음", "앞차에 빠르게 가까워지면 삐삐삐 (25km/h 이상)", Prefs.bool(this, "fcw", true)) {
            Prefs.putBool(this, "fcw", it)
        }
        toggleRow("깜빡이 소리 들리면 경고 안 함", "마이크로 '딸깍' 소리를 들어요", Prefs.turnDetect(this)) {
            Prefs.putBool(this, "turn_detect", it)
            if (it && !granted(Manifest.permission.RECORD_AUDIO)) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 5)
            DriveService.reload(this)
        }
        sub("HUD에서 '카메라' 버튼을 켜고, 똑바로 달릴 때 노란 중앙선이 차선 가운데 오도록 중앙 보정을 맞추세요.")
        if (adv) {
            numberField("이 속도 이상일 때만 경고 (km/h)", "ldw_speed", 60)
            sub("경고 민감도")
            chips(listOf("둔감", "보통", "민감"), Prefs.int(this, "ldw_level", 1)) { Prefs.putInt(this, "ldw_level", it) }
            sub("전방 추돌 경고 시점")
            chips(listOf("빠르게", "보통", "늦게"), Prefs.int(this, "fcw_level", 1)) { Prefs.putInt(this, "fcw_level", it) }
            sub("깜빡이 소리 감도")
            chips(listOf("낮음", "보통", "높음"), Prefs.turnSens(this)) { Prefs.putInt(this, "turn_sens", it); DriveService.reload(this) }
        }
        numberField("중앙 보정 (%, − 왼쪽 / + 오른쪽)", "ldw_center", 0, signed = true)
    }

    private fun hotspotCard() {
        card("핫스팟 자동 켜기 (삼성)", "일반 앱은 핫스팟을 못 켜서 '모드 및 루틴'에 맡겨요")
        sub("루틴 → + → 조건 '충전 상태: 충전 중' → 동작 '모바일 핫스팟 켜기' → 저장. 충전이 끊기면 자동으로 꺼져요.")
        pillRow(pill("모드 및 루틴 열기") {
            if (!Actions.launchApp(this, "com.samsung.android.app.routines")) open(Intent(Settings.ACTION_WIRELESS_SETTINGS))
        })
    }

    // ---------- 업데이트 ----------

    private fun updateCard() {
        val l = latest
        val mine = Updater.currentCode(this)
        val newer = l != null && l.code > mine
        card(
            if (newer) "새 버전이 있어요" else "업데이트",
            if (newer) "v1.${l!!.code} (지금 v${Updater.currentName(this)})" else "지금 v${Updater.currentName(this)}",
            if (newer) ACCENT else null,
        )
        updateLine = sub(if (newer) "누르면 내려받아 바로 설치 화면을 열어요." else "새 버전을 확인하려면 누르세요.")
        pillRow(
            pill(if (newer) "지금 업데이트" else "업데이트 확인", if (newer) Style.FILLED else Style.OUTLINE) {
                if (newer) startUpdate(l!!) else checkUpdate(auto = false)
            },
            pill("다운로드 페이지") { open(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.DOWNLOAD_PAGE))) },
        )
    }

    private fun checkUpdate(auto: Boolean) {
        val sp = Prefs.sp(this)
        if (auto && System.currentTimeMillis() - sp.getLong("upd_checked", 0) < 3 * 3600_000L) {
            val code = sp.getInt("upd_code", 0)
            val url = sp.getString("upd_url", "") ?: ""
            if (code > 0 && url.isNotEmpty() && latest == null) { latest = Updater.Release(code, url); build() }
            return
        }
        if (!auto) toast("확인 중…")
        Thread {
            val r = try { Updater.fetchLatest() } catch (e: Exception) { null }
            runOnUiThread {
                if (r != null) {
                    sp.edit().putLong("upd_checked", System.currentTimeMillis()).putInt("upd_code", r.code).putString("upd_url", r.url).apply()
                    latest = r
                    if (!auto && r.code <= Updater.currentCode(this)) toast("최신 버전이에요")
                    build()
                } else if (!auto) {
                    toast("확인하지 못했어요. 인터넷 연결을 확인해 주세요.")
                }
            }
        }.start()
    }

    private fun startUpdate(r: Updater.Release) {
        if (downloading) return
        downloading = true
        updateLine?.text = "내려받는 중… 0%"
        Thread {
            try {
                val f = Updater.download(this, r) { p -> runOnUiThread { updateLine?.text = "내려받는 중… $p%" } }
                runOnUiThread {
                    downloading = false
                    updateLine?.text = "설치 화면을 열어요"
                    if (!Updater.install(this, f)) {
                        toast("'이 출처 허용'을 켠 뒤 돌아와서 '지금 업데이트'를 다시 누르세요")
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    downloading = false
                    updateLine?.text = "내려받지 못했어요: ${e.javaClass.simpleName}"
                }
            }
        }.start()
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
            runOnUiThread { toast(msg); build() }
        }.start()
    }

    // =====================================================================
    //  모양 도우미 (카드, 알약 버튼, 스위치 줄 …)
    // =====================================================================

    private enum class Style { OUTLINE, FILLED, DANGER }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun round(fill: Int, stroke: Int?, radiusDp: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(fill)
        g.setCornerRadius(dp(radiusDp).toFloat())
        if (stroke != null) g.setStroke(dp(1), stroke)
        return g
    }

    /** 새 카드를 만들고, 이후 항목은 이 카드 안에 들어감 */
    private fun card(title: String, subtitle: String?, accent: Int? = null) {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = round(CARD, accent?.let { (it and 0x00FFFFFF) or 0x66000000 } ?: LINE, 18)
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(0, dp(10), 0, 0)
        page.addView(c, lp)
        cur = c
        c.addView(TextView(this).apply {
            text = title
            setTextColor(accent ?: TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
        })
        if (subtitle != null) sub(subtitle)
    }

    private fun section(t: String) {
        cur.addView(TextView(this).apply {
            text = t
            setTextColor(ACCENT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
            setPadding(0, dp(12), 0, dp(2))
        })
    }

    private fun sub(t: String): TextView {
        val v = TextView(this).apply {
            text = t
            setTextColor(SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(3), 0, dp(3))
        }
        cur.addView(v)
        return v
    }

    /** 이름: 값 한 줄 */
    private fun info(name: String, value: String) {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))
        }
        line.addView(TextView(this).apply {
            text = name
            setTextColor(SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(TextView(this).apply {
            text = value
            setTextColor(TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.END
            setTextIsSelectable(true)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f))
        cur.addView(line)
    }

    private fun chip(t: String, col: Int) = TextView(this).apply {
        text = t
        setTextColor(col)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
        setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = round(Color.TRANSPARENT, col, 14)
    }

    private fun pill(t: String, style: Style = Style.OUTLINE, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = t
            gravity = Gravity.CENTER
            setSingleLine(true)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            minimumHeight = dp(40)
            when (style) {
                Style.FILLED -> { setTextColor(Color.BLACK); background = round(ACCENT, ACCENT, 20) }
                Style.OUTLINE -> { setTextColor(ACCENT); background = round((ACCENT and 0x00FFFFFF) or 0x1A000000, ACCENT, 20) }
                Style.DANGER -> { setTextColor(BAD); background = round(Color.TRANSPARENT, BAD, 20) }
            }
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun pillRow(vararg pills: View) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))
        }
        pills.forEachIndexed { i, p ->
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            if (i > 0) lp.setMargins(dp(8), 0, 0, 0)
            row.addView(p, lp)
        }
        cur.addView(row)
    }

    /** 글자(+설명) 왼쪽, 스위치 오른쪽 */
    private fun toggleRow(t: String, desc: String?, value: Boolean, onChange: (Boolean) -> Unit) {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = t
            setTextColor(TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        })
        if (desc != null) texts.addView(TextView(this).apply {
            text = desc
            setTextColor(SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })
        line.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(Switch(this).apply {
            isChecked = value
            setOnCheckedChangeListener { _, on -> onChange(on) }
        })
        if (cur == page) {
            // 카드 밖(맨 아래 고급 설정)도 카드 모양으로
            line.setPadding(dp(16), dp(12), dp(16), dp(12))
            line.background = round(CARD, LINE, 18)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, dp(10), 0, 0)
            page.addView(line, lp)
        } else {
            cur.addView(line)
        }
    }

    /** 짧은 선택지는 가로 칩으로 */
    private fun chips(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(6))
        }
        options.forEachIndexed { i, o ->
            val on = i == selected
            val v = TextView(this).apply {
                text = o
                gravity = Gravity.CENTER
                setSingleLine(true)
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
                setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD)
                setTextColor(if (on) Color.BLACK else TEXT)
                background = round(if (on) ACCENT else Color.TRANSPARENT, if (on) ACCENT else LINE, 16)
                isClickable = true
                setOnClickListener { onSelect(i); page.post { build() } }
            }
            val lp = LinearLayout.LayoutParams(0, dp(36), 1f)
            lp.setMargins(if (i == 0) 0 else dp(6), 0, 0, 0)
            row.addView(v, lp)
        }
        cur.addView(row)
    }

    /** 긴 선택지는 세로 목록으로 */
    private fun radio(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        val g = RadioGroup(this)
        val ids = options.map { View.generateViewId() }
        options.forEachIndexed { i, o ->
            g.addView(RadioButton(this).apply {
                id = ids[i]
                text = o
                setTextColor(TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(dp(6), dp(8), 0, dp(8))
            })
        }
        if (selected in ids.indices) g.check(ids[selected])
        g.setOnCheckedChangeListener { _, checked ->
            val idx = ids.indexOf(checked)
            if (idx >= 0) onSelect(idx)
        }
        cur.addView(g)
    }

    private fun numberField(title: String, key: String, def: Int, signed: Boolean = false) {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        line.addView(TextView(this).apply {
            text = title
            setTextColor(TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(EditText(this).apply {
            inputType = if (signed) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED else InputType.TYPE_CLASS_NUMBER
            setText(Prefs.int(this@MainActivity, key, def).toString())
            setTextColor(ACCENT)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            addTextChangedListener(watcher { s -> s.toIntOrNull()?.let { Prefs.putInt(this@MainActivity, key, it) } })
        }, LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT))
        cur.addView(line)
    }

    private fun textField(title: String, key: String, def: String, hintText: String) {
        sub(title)
        cur.addView(EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            hint = hintText
            setText(Prefs.str(this@MainActivity, key, def))
            setTextColor(TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            addTextChangedListener(watcher { s -> Prefs.putStr(this@MainActivity, key, s.trim()) })
        })
    }

    private fun watcher(f: (String) -> Unit) = object : TextWatcher {
        override fun afterTextChanged(s: Editable?) = f(s?.toString() ?: "")
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
    }

    // =====================================================================
    //  기타
    // =====================================================================

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun accessibilityOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: return false
        return s.contains(packageName)
    }

    private fun notifAccess(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return s.contains(packageName)
    }

    private fun pickApp(onPick: (String) -> Unit) {
        val pm = packageManager
        @Suppress("DEPRECATION")
        val list = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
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
        try { startActivity(i) } catch (e: Exception) { toast("이 기기에서는 해당 화면을 열 수 없어요") }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun time(ms: Long) = SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(Date(ms))
}
