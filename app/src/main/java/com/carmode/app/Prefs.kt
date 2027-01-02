package com.carmode.app

import android.content.Context
import android.content.SharedPreferences

/** 모든 설정값을 한곳에서 관리합니다. */
object Prefs {
    const val ROLE_NONE = 0
    const val ROLE_PHONE = 1   // 핫스팟을 켜고 목적지를 보내는 기기
    const val ROLE_TABLET = 2  // 목적지를 받아 내비를 여는 기기
    const val ROLE_HUD = 3     // 다른 폰 핫스팟에 붙어 목적지·티맵 정보를 받아 HUD를 띄우는 폰

    const val DEF_ROUTE = "tmap://route?rGoName={name}&rGoX={lng}&rGoY={lat}"
    const val DEF_SEARCH = "tmap://search?name={name}"

    /** 티맵 버전마다 다른 경로 안내 주소 형식 (구버전 대비 후보) */
    val ROUTE_CANDIDATES = listOf(
        "tmap://route?rGoName={name}&rGoX={lng}&rGoY={lat}",
        "tmap://route?goalname={name}&goalx={lng}&goaly={lat}",
        "tmap://?rGoName={name}&rGoX={lng}&rGoY={lat}",
        "tmap://route?goalName={name}&goalX={lng}&goalY={lat}",
        "tmap://route?rGoName={name}&rGoX={lng}&rGoY={lat}&rSOpt=0",
        "geo:{lat},{lng}?q={lat},{lng}({name})",
    )

    /** 좌표 없이 이름만 있을 때(티맵에서 바꾼 목적지) 쓰는 검색 형식 후보 */
    val SEARCH_CANDIDATES = listOf(
        "tmap://search?name={name}",
        "tmap://search?keyword={name}",
        "tmap://?search={name}",
        "tmap://route?rGoName={name}",
        "geo:0,0?q={name}",
    )
    const val DEF_NAV = "com.skt.tmap.ku"

    fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences("carmode", Context.MODE_PRIVATE)

    fun bool(c: Context, k: String, d: Boolean) = sp(c).getBoolean(k, d)
    fun int(c: Context, k: String, d: Int) = sp(c).getInt(k, d)
    fun str(c: Context, k: String, d: String): String = sp(c).getString(k, d) ?: d

    fun putBool(c: Context, k: String, v: Boolean) = sp(c).edit().putBoolean(k, v).apply()
    fun putInt(c: Context, k: String, v: Int) = sp(c).edit().putInt(k, v).apply()
    fun putStr(c: Context, k: String, v: String) = sp(c).edit().putString(k, v).apply()

    fun enabled(c: Context) = bool(c, "enabled", true)
    fun carMode(c: Context) = bool(c, "car_mode", false)
    fun setCarMode(c: Context, v: Boolean) = putBool(c, "car_mode", v)
    fun role(c: Context) = int(c, "role", ROLE_NONE)

    fun onDelay(c: Context) = int(c, "on_delay", 3).coerceIn(0, 120)
    fun offDelay(c: Context) = int(c, "off_delay", 15).coerceIn(0, 600)
    fun launchGap(c: Context) = int(c, "launch_gap", 2).coerceIn(0, 30)

    /** 0 모두, 1 USB만, 2 AC(시거잭 어댑터)만, 3 무선충전 제외 */
    fun chargerFilter(c: Context) = int(c, "charger_filter", 0)

    fun goHome(c: Context) = bool(c, "go_home", true)
    fun killApps(c: Context) = bool(c, "kill_apps", true)
    fun screenOff(c: Context) = bool(c, "screen_off", false)

    fun navPkg(c: Context) = str(c, "nav_pkg", DEF_NAV).ifBlank { DEF_NAV }
    fun openMode(c: Context) = int(c, "open_mode", 0)
    fun routeTpl(c: Context) = str(c, "route_tpl", DEF_ROUTE).ifBlank { DEF_ROUTE }
    fun searchTpl(c: Context) = str(c, "search_tpl", DEF_SEARCH).ifBlank { DEF_SEARCH }

    // HUD · 블랙박스 · 차선이탈
    fun driveOnStart(c: Context) = bool(c, "drive_on_start", false)
    /** HUD 글자색 */
    val HUD_COLORS = listOf("앰버", "그린", "블루", "화이트", "레드")
    fun hudColor(c: Context) = int(c, "hud_color", 0)
    fun hudBright(c: Context) = bool(c, "hud_bright", true)
    fun recEnabled(c: Context) = bool(c, "rec_enabled", true)
    fun recAudio(c: Context) = bool(c, "rec_audio", false)
    /** 0 FHD, 1 HD */
    fun recQuality(c: Context) = int(c, "rec_quality", 0)
    fun recCapGb(c: Context) = int(c, "rec_cap_gb", 64).coerceIn(2, 1024)
    fun segMinutes(c: Context) = int(c, "seg_min", 1).coerceIn(1, 5)
    /** 충격 감지 기준 (G) */
    fun gThreshold(c: Context) = when (int(c, "g_level", 1)) { 0 -> 2.0f; 2 -> 1.0f; else -> 1.5f }
    fun ldwEnabled(c: Context) = bool(c, "ldw_enabled", true)
    fun ldwSpeed(c: Context) = int(c, "ldw_speed", 60).coerceIn(0, 200)
    fun ldwThreshold(c: Context) = when (int(c, "ldw_level", 1)) { 0 -> 0.42f; 2 -> 0.28f; else -> 0.35f }

    /** 깜빡이 소리 감지 (마이크) */
    fun turnDetect(c: Context) = bool(c, "turn_detect", true)
    fun turnSens(c: Context) = int(c, "turn_sens", 1)

    fun launchApps(c: Context): MutableList<String> =
        str(c, "launch_apps", "").split(",").filter { it.isNotBlank() }.toMutableList()

    fun setLaunchApps(c: Context, list: List<String>) = putStr(c, "launch_apps", list.joinToString(","))
}
