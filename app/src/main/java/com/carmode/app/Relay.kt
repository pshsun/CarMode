package com.carmode.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.widget.Toast
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * 폰 → 태블릿 목적지 전달.
 * 폰(핫스팟)이 작은 서버를 열어 두고, 태블릿이 3초마다 "새 목적지 있어?" 하고 물어봅니다.
 * 태블릿은 폰 핫스팟에 붙어 있으므로 폰 주소 = 태블릿 Wi-Fi의 게이트웨이 주소입니다.
 */
object Relay {
    private const val TAG = "CarMode"
    const val PORT = 47800
    const val MAX_AGE_MS = 10 * 60 * 1000L  // 10분 지난 목적지는 무시

    data class Dest(
        val name: String,
        val address: String?,
        val url: String?,
        val lat: Double?,
        val lng: Double?,
    )

    data class PollResult(
        val ok: Boolean,
        val host: String?,
        val id: Long,
        val text: String?,
        val error: String?,
    )

    // ---------- 폰 쪽 ----------

    fun setPending(c: Context, text: String, fromNav: Boolean = false) {
        Prefs.sp(c).edit()
            .putLong("pending_id", System.currentTimeMillis())
            .putString("pending_text", text)
            .putBoolean("pending_from_nav", fromNav)
            .apply()
    }

    // ---------- 태블릿 → 폰: 티맵 남은 거리·도착 시각 ----------

    private fun b64(s: String?) = Base64.encodeToString((s ?: "").toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    private fun unb64(s: String) = String(Base64.decode(s, Base64.NO_WRAP), Charsets.UTF_8)

    /** 태블릿에서 폰으로 보냄: NAV <남은km> <도착시각> <목적지> */
    fun pushNav(c: Context, info: TmapParse.Info, dest: String?) {
        val found = findPhone(c) ?: return
        val (net, host) = found
        try {
            val sock: Socket = net?.socketFactory?.createSocket() ?: Socket()
            sock.use { s ->
                s.connect(InetSocketAddress(host, PORT), 2000)
                s.soTimeout = 3000
                val line = "NAV ${info.remainKm} ${b64(info.eta)} ${b64(dest)}\n"
                s.getOutputStream().apply { write(line.toByteArray(Charsets.UTF_8)); flush() }
                BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8)).readLine()
            }
        } catch (e: Exception) {
            Log.w(TAG, "티맵 정보 보내기 실패", e)
        }
    }

    /** 폰(핫스팟)이 지금 아는 길안내 상태: NAVS <남은km 또는 -1> <도착시각> <목적지> */
    fun navStatusLine(): String {
        val dest = DriveState.navText?.takeIf { System.currentTimeMillis() - DriveState.navTime < 30 * 60_000L }
        return "NAVS ${NavInfo.currentLeft()} ${b64(NavInfo.eta)} ${b64(dest)}\n"
    }

    private var lastNavsKey = ""

    /** HUD 폰: 핫스팟 폰에 길안내 상태를 물어봄 */
    fun pollNav(c: Context) {
        val found = findPhone(c) ?: return
        val (net, host) = found
        try {
            val sock: Socket = net?.socketFactory?.createSocket() ?: Socket()
            sock.use { s ->
                s.connect(InetSocketAddress(host, PORT), 2000)
                s.soTimeout = 3000
                s.getOutputStream().apply { write("GETNAV\n".toByteArray(Charsets.UTF_8)); flush() }
                val line = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8)).readLine() ?: ""
                if (!line.startsWith("NAVS ")) return
                val p = line.trim().split(" ")
                val km = p.getOrNull(1)?.toDoubleOrNull() ?: -1.0
                val eta = p.getOrNull(2)?.let { unb64(it) }?.ifEmpty { null }
                val dest = p.getOrNull(3)?.let { unb64(it) }?.ifEmpty { null }
                // 값이 바뀔 때만 새로 맞춤 (그 사이엔 이 폰에서 달린 거리만큼 줄여 감)
                val key = "$km|$eta"
                if (km >= 0 && key != lastNavsKey) {
                    lastNavsKey = key
                    NavInfo.update(TmapParse.Info(km, eta), fromTablet = true)
                }
                if (dest != null) {
                    val isNew = dest != DriveState.navText
                    DriveState.navText = dest
                    DriveState.navTime = System.currentTimeMillis()
                    if (isNew && Prefs.bool(c, "hud_on_nav", true)) openHud(c)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "길안내 상태 받기 실패", e)
        }
    }

    /** HUD 화면 띄우기 (다른 앱 위에 표시 권한 필요) */
    fun openHud(c: Context) {
        Handler(Looper.getMainLooper()).post {
            try {
                c.applicationContext.startActivity(
                    Intent(c.applicationContext, DriveActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) {
                Log.w(TAG, "HUD 띄우기 실패", e)
            }
        }
    }

    /** 폰에서 받음 */
    fun receiveNav(line: String) {
        val p = line.trim().split(" ")
        if (p.size < 2) return
        val km = p[1].toDoubleOrNull() ?: return
        val eta = p.getOrNull(2)?.let { unb64(it) }?.ifEmpty { null }
        val dest = p.getOrNull(3)?.let { unb64(it) }?.ifEmpty { null }
        NavInfo.update(TmapParse.Info(km, eta), fromTablet = true)
        // 폰에 티맵 길안내가 없으면 태블릿의 목적지를 씀
        if (dest != null && (DriveState.navText == null || System.currentTimeMillis() - DriveState.navTime > 60_000)) {
            DriveState.navText = dest
            DriveState.navTime = System.currentTimeMillis()
        }
    }

    // ---------- 태블릿 쪽 ----------

    fun findPhone(c: Context): Pair<Network?, String>? {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        var wifi: Network? = null
        var gw: String? = null
        @Suppress("DEPRECATION")
        val nets = cm.allNetworks
        for (n in nets) {
            val caps = cm.getNetworkCapabilities(n) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            wifi = n
            val lp = cm.getLinkProperties(n) ?: continue
            for (r in lp.routes) {
                val g = r.gateway
                if (r.isDefaultRoute && g is Inet4Address) {
                    gw = g.hostAddress
                    break
                }
            }
            if (gw != null) break
        }
        val manual = Prefs.str(c, "phone_ip", "").trim()
        val host = if (manual.isNotEmpty()) manual else gw ?: return null
        return Pair(wifi, host)
    }

    fun poll(c: Context): PollResult {
        val found = findPhone(c)
            ?: return PollResult(false, null, 0, null, "Wi-Fi(폰 핫스팟)에 연결되어 있지 않아요")
        val (net, host) = found
        return try {
            val sock: Socket = net?.socketFactory?.createSocket() ?: Socket()
            sock.use { s ->
                s.connect(InetSocketAddress(host, PORT), 2000)
                s.soTimeout = 3000
                val out = s.getOutputStream()
                out.write("GET\n".toByteArray(Charsets.UTF_8))
                out.flush()
                val line = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                    .readLine() ?: ""
                if (line.startsWith("DEST ")) {
                    val parts = line.split(" ", limit = 3)
                    val id = parts[1].toLong()
                    val text = String(Base64.decode(parts[2], Base64.NO_WRAP), Charsets.UTF_8)
                    PollResult(true, host, id, text, null)
                } else {
                    PollResult(true, host, 0, null, null)
                }
            }
        } catch (e: Exception) {
            PollResult(false, host, 0, null, "폰($host)에 연결 실패: ${e.javaClass.simpleName}\n폰에서 카모드가 '폰' 역할로 실행 중인지 확인하세요.")
        }
    }

    fun handleIncoming(c: Context, id: Long, text: String, force: Boolean = false) {
        val sp = Prefs.sp(c)
        if (!force && id <= sp.getLong("last_dest_id", 0)) return
        sp.edit().putLong("last_dest_id", id).putString("last_dest_text", text).apply()
        if (Prefs.role(c) == Prefs.ROLE_HUD) {
            openHud(c)
        } else {
            Handler(Looper.getMainLooper()).post { openDestination(c.applicationContext, text) }
        }
    }

    // ---------- 공통: 공유 텍스트 해석 & 내비 열기 ----------

    private val urlRe = Regex("""https?://\S+""")
    private val latLngRe = Regex("""(3[3-8]\.\d{3,})\D{1,12}?(12[4-9]\.\d{3,})""")
    private val lngLatRe = Regex("""(12[4-9]\.\d{3,})\D{1,12}?(3[3-8]\.\d{3,})""")
    private val tagRe = Regex("""^\[[^\]]{1,15}\]\s*""")

    fun parse(raw: String): Dest {
        val url = urlRe.find(raw)?.value
        var lat: Double? = null
        var lng: Double? = null
        val m1 = latLngRe.find(raw)
        if (m1 != null) {
            lat = m1.groupValues[1].toDoubleOrNull()
            lng = m1.groupValues[2].toDoubleOrNull()
        } else {
            val m2 = lngLatRe.find(raw)
            if (m2 != null) {
                lng = m2.groupValues[1].toDoubleOrNull()
                lat = m2.groupValues[2].toDoubleOrNull()
            }
        }
        val lines = raw.lines()
            .map { urlRe.replace(it, "").trim() }
            .map { tagRe.replace(it, "").trim() }
            .filter { it.isNotEmpty() && !latLngRe.containsMatchIn(it) && !lngLatRe.containsMatchIn(it) }
        val name = lines.firstOrNull() ?: raw.trim()
        return Dest(name, lines.getOrNull(1), url, lat, lng)
    }

    fun fill(tpl: String, d: Dest): String =
        tpl.replace("{name}", Uri.encode(d.name))
            .replace("{address}", Uri.encode(d.address ?: d.name))
            .replace("{lat}", d.lat?.toString() ?: "")
            .replace("{lng}", d.lng?.toString() ?: "")

    /**
     * 열기 방식
     * 0 자동: 좌표 있으면 경로 템플릿 → 링크 있으면 링크 → 아니면 검색 템플릿
     * 1 링크 그대로 열기
     * 2 URL 스킴만 (좌표 있으면 경로, 없으면 검색 템플릿)
     * 3 장소명을 복사하고 내비만 실행 (검색창에 붙여넣기)
     */
    fun openDestination(c: Context, raw: String) {
        val d = parse(raw)
        val hasXY = d.lat != null && d.lng != null
        val ok = when (Prefs.openMode(c)) {
            1 -> d.url != null && openLink(c, d.url)
            2 -> openUri(c, fill(if (hasXY) Prefs.routeTpl(c) else Prefs.searchTpl(c), d))
            3 -> false
            else -> when {
                hasXY -> openUri(c, fill(Prefs.routeTpl(c), d))
                d.url != null -> openLink(c, d.url)
                else -> openUri(c, fill(Prefs.searchTpl(c), d))
            }
        }
        if (!ok) copyAndLaunch(c, d)
    }

    private fun openLink(c: Context, url: String): Boolean {
        val base = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            c.startActivity(Intent(base).setPackage(Prefs.navPkg(c))); true
        } catch (e: ActivityNotFoundException) {
            openUri(c, url)
        } catch (e: Exception) {
            false
        }
    }

    fun openUri(c: Context, uri: String): Boolean {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // geo: 주소는 여러 지도 앱이 받으므로 내비 앱으로 지정
        if (uri.startsWith("geo:")) i.setPackage(Prefs.navPkg(c))
        return try {
            c.startActivity(i); true
        } catch (e: Exception) {
            Log.w(TAG, "열기 실패: $uri", e); false
        }
    }

    private fun copyAndLaunch(c: Context, d: Dest) {
        try {
            c.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("목적지", d.name))
        } catch (_: Exception) { }
        Actions.launchApp(c, Prefs.navPkg(c))
        Toast.makeText(c, "목적지를 복사했어요. 검색창에 붙여넣으세요: ${d.name}", Toast.LENGTH_LONG).show()
    }
}

/** 폰에서 도는 아주 작은 서버 */
class RelayServer(private val ctx: Context) {
    @Volatile private var ss: ServerSocket? = null
    @Volatile private var alive = false

    fun start() {
        if (alive) return
        alive = true
        Thread {
            while (alive) {
                try {
                    val s = ServerSocket()
                    s.reuseAddress = true
                    s.bind(InetSocketAddress(Relay.PORT))
                    ss = s
                    while (alive && !s.isClosed) {
                        val client = s.accept()
                        Thread { handle(client) }.start()
                    }
                } catch (e: Exception) {
                    if (alive) Log.w("CarMode", "서버 재시작", e)
                }
                try { ss?.close() } catch (_: Exception) { }
                if (alive) try { Thread.sleep(3000) } catch (_: InterruptedException) { }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun handle(sock: Socket) {
        try {
            sock.use { s ->
                s.soTimeout = 5000
                val line = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                    .readLine() ?: ""
                if (line.startsWith("GETNAV")) {
                    s.getOutputStream().apply { write(Relay.navStatusLine().toByteArray(Charsets.UTF_8)); flush() }
                    return@use
                }
                if (line.startsWith("NAV ")) {
                    Relay.receiveNav(line)
                    s.getOutputStream().apply { write("OK\n".toByteArray(Charsets.UTF_8)); flush() }
                    return@use
                }
                val sp = Prefs.sp(ctx)
                val id = sp.getLong("pending_id", 0)
                val text = sp.getString("pending_text", "") ?: ""
                // 10분이 지나도 폰 티맵 길안내가 계속 중이면 계속 보내줌
                // (태블릿이 늦게 켜져도 지금 목적지를 받을 수 있게). 길안내가 끝나면 10분 규칙만.
                val age = System.currentTimeMillis() - id
                val navOn = DriveState.navText != null
                val fresh = id > 0 && text.isNotEmpty() &&
                    (age < Relay.MAX_AGE_MS || (navOn && age < 12 * 3600_000L))
                val resp = if (line.startsWith("GET") && fresh) {
                    val b64 = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    "DEST $id $b64\n"
                } else {
                    "NONE\n"
                }
                s.getOutputStream().apply { write(resp.toByteArray(Charsets.UTF_8)); flush() }
            }
        } catch (_: Exception) { }
    }

    fun stop() {
        alive = false
        try { ss?.close() } catch (_: Exception) { }
    }
}

/** 태블릿에서 3초마다 폰에 물어보는 작업 */
class RelayPoller(private val ctx: Context) {
    @Volatile private var running = false

    fun start() {
        if (running) return
        running = true
        Thread {
            while (running) {
                val r = Relay.poll(ctx)
                if (r.text != null) Relay.handleIncoming(ctx, r.id, r.text)
                if (Prefs.role(ctx) == Prefs.ROLE_HUD) Relay.pollNav(ctx)
                try { Thread.sleep(3000) } catch (_: InterruptedException) { break }
            }
        }.apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
    }
}
