package com.carmode.app

import android.content.Context
import android.location.Location
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * 제한속도 찾기
 * 1) 단속카메라: 경찰청 '전국무인교통단속카메라표준데이터' CSV를 불러와 두면, 진행 방향 앞 1km 안의 카메라와 제한속도를 찾습니다. (인터넷 불필요)
 * 2) 도로 제한속도: 오픈스트리트맵(Overpass)에서 지금 달리는 도로의 maxspeed를 가져옵니다. (인터넷 필요)
 * 카메라가 앞에 있으면 카메라 제한속도를, 없으면 도로 제한속도를 씁니다.
 */
object SpeedLimit {
    private const val TAG = "CarMode"
    private const val CELL = 0.01  // 격자 한 칸 ≈ 1km

    // 카메라 (메모리)
    private var camLat = FloatArray(0)
    private var camLon = FloatArray(0)
    private var camLim = IntArray(0)
    private var grid: HashMap<Long, IntArray> = HashMap()
    @Volatile private var loaded = false

    // 도로 (오픈스트리트맵)
    private val net = Executors.newSingleThreadExecutor()
    @Volatile private var osmBusy = false
    @Volatile private var osmLimit = 0
    @Volatile private var osmAt = 0L
    private var osmLat = 0.0
    private var osmLon = 0.0
    private var lastQueryAt = 0L

    // 진행 방향
    private var lastLoc: Location? = null
    private var heading = -1f

    private fun file(c: Context) = File(c.filesDir, "cameras.bin")

    fun cameraCount(c: Context): Int {
        ensureLoaded(c)
        return camLat.size
    }

    // ---------- 카메라 파일 불러오기 ----------

    /** CSV를 읽어 저장. 반환: 불러온 카메라 수 (제한속도가 있는 것만) */
    fun importCsv(c: Context, uri: Uri): Int {
        val bytes = c.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("파일을 열 수 없어요")
        val text = decode(bytes)
        val lines = text.split("\n")
        if (lines.isEmpty()) throw IllegalStateException("빈 파일이에요")
        val header = splitCsv(lines[0])
        fun col(name: String) = header.indexOfFirst { it.contains(name) }
        val iLat = col("위도")
        val iLon = col("경도")
        val iLim = col("제한속도")
        if (iLat < 0 || iLon < 0 || iLim < 0) {
            throw IllegalStateException("위도·경도·제한속도 열을 찾지 못했어요. 전국무인교통단속카메라표준데이터 CSV가 맞는지 확인해 주세요.")
        }
        val la = ArrayList<Float>(); val lo = ArrayList<Float>(); val li = ArrayList<Int>()
        for (k in 1 until lines.size) {
            val f = splitCsv(lines[k])
            if (f.size <= maxOf(iLat, iLon, iLim)) continue
            val lat = f[iLat].trim().toDoubleOrNull() ?: continue
            val lon = f[iLon].trim().toDoubleOrNull() ?: continue
            val lim = f[iLim].trim().toDoubleOrNull()?.toInt() ?: continue
            if (lim <= 0 || lim > 150 || lat !in 33.0..39.0 || lon !in 124.0..132.0) continue
            la.add(lat.toFloat()); lo.add(lon.toFloat()); li.add(lim)
        }
        DataOutputStream(file(c).outputStream().buffered()).use { out ->
            out.writeInt(la.size)
            for (i in la.indices) { out.writeFloat(la[i]); out.writeFloat(lo[i]); out.writeShort(li[i]) }
        }
        loaded = false
        ensureLoaded(c)
        return la.size
    }

    private fun decode(bytes: ByteArray): String {
        var b = bytes
        if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) b = b.copyOfRange(3, b.size)
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(b)).toString()
        } catch (e: CharacterCodingException) {
            String(b, Charset.forName("EUC-KR"))  // 공공데이터 CSV는 보통 EUC-KR
        }.replace("\r", "")
    }

    private fun splitCsv(line: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var q = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && q && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                ch == '"' -> q = !q
                ch == ',' && !q -> { out.add(sb.toString()); sb.setLength(0) }
                else -> sb.append(ch)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }

    private fun key(lat: Double, lon: Double): Long =
        Math.floor(lat / CELL).toLong() * 100_000L + Math.floor(lon / CELL).toLong()

    @Synchronized
    private fun ensureLoaded(c: Context) {
        if (loaded) return
        loaded = true
        val f = file(c)
        if (!f.exists()) { camLat = FloatArray(0); camLon = FloatArray(0); camLim = IntArray(0); grid = HashMap(); return }
        try {
            DataInputStream(f.inputStream().buffered()).use { inp ->
                val n = inp.readInt()
                val la = FloatArray(n); val lo = FloatArray(n); val li = IntArray(n)
                for (i in 0 until n) { la[i] = inp.readFloat(); lo[i] = inp.readFloat(); li[i] = inp.readShort().toInt() }
                val g = HashMap<Long, ArrayList<Int>>()
                for (i in 0 until n) g.getOrPut(key(la[i].toDouble(), lo[i].toDouble())) { ArrayList() }.add(i)
                val gg = HashMap<Long, IntArray>()
                for ((k, v) in g) gg[k] = v.toIntArray()
                camLat = la; camLon = lo; camLim = li; grid = gg
            }
        } catch (e: Exception) {
            Log.w(TAG, "카메라 파일 읽기 실패", e)
        }
    }

    // ---------- 위치가 바뀔 때마다 ----------

    fun onLocation(c: Context, loc: Location, kmh: Float) {
        updateHeading(loc, kmh)

        // 1) 앞쪽 단속카메라
        var camDist = -1
        var camLimit = 0
        if (Prefs.bool(c, "cam_alert", true) && kmh > 5f && heading >= 0f) {
            ensureLoaded(c)
            val best = nearestCameraAhead(loc.latitude, loc.longitude, heading)
            if (best != null) { camDist = best.first; camLimit = best.second }
        }
        DriveState.camDistM = camDist
        DriveState.camLimit = camLimit

        // 2) 도로 제한속도
        if (Prefs.bool(c, "osm_limit", true)) maybeQueryOsm(loc, kmh) else osmLimit = 0
        val now = SystemClock.elapsedRealtime()
        val osmValid = osmLimit > 0 && now - osmAt < 90_000 &&
            dist(loc.latitude, loc.longitude, osmLat, osmLon) < 600
        DriveState.limitKmh = when {
            camLimit > 0 -> camLimit
            osmValid -> osmLimit
            else -> 0
        }
        DriveState.limitFromCam = camLimit > 0
    }

    private fun updateHeading(loc: Location, kmh: Float) {
        if (loc.hasBearing() && kmh > 8f) {
            heading = loc.bearing
        } else {
            val p = lastLoc
            if (p != null && kmh > 5f && p.distanceTo(loc) > 15f) heading = p.bearingTo(loc).let { if (it < 0) it + 360f else it }
        }
        if (lastLoc == null || lastLoc!!.distanceTo(loc) > 15f) lastLoc = loc
    }

    private fun dist(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val x = (lon2 - lon1) * 111_320.0 * cos(Math.toRadians((lat1 + lat2) / 2))
        val y = (lat2 - lat1) * 110_540.0
        return sqrt(x * x + y * y)
    }

    private fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val x = (lon2 - lon1) * cos(Math.toRadians((lat1 + lat2) / 2))
        val y = lat2 - lat1
        val b = Math.toDegrees(atan2(x, y))
        return if (b < 0) b + 360 else b
    }

    private fun angleDiff(a: Double, b: Double): Double {
        val d = abs(a - b) % 360
        return if (d > 180) 360 - d else d
    }

    /** 진행 방향 ±30° 안, 1km 이내 가장 가까운 카메라 (거리 m, 제한속도) */
    private fun nearestCameraAhead(lat: Double, lon: Double, head: Float): Pair<Int, Int>? {
        if (camLat.isEmpty()) return null
        var bestD = Double.MAX_VALUE
        var bestI = -1
        val kLat = Math.floor(lat / CELL).toLong()
        val kLon = Math.floor(lon / CELL).toLong()
        for (dy in -1..1) for (dx in -1..1) {
            val ids = grid[(kLat + dy) * 100_000L + (kLon + dx)] ?: continue
            for (i in ids) {
                val d = dist(lat, lon, camLat[i].toDouble(), camLon[i].toDouble())
                if (d > 1000 || d < 15) continue
                val ad = angleDiff(bearing(lat, lon, camLat[i].toDouble(), camLon[i].toDouble()), head.toDouble())
                if (ad > 30) continue
                if (d < bestD) { bestD = d; bestI = i }
            }
        }
        return if (bestI >= 0) Pair(bestD.toInt(), camLim[bestI]) else null
    }

    // ---------- 오픈스트리트맵 ----------

    private fun maybeQueryOsm(loc: Location, kmh: Float) {
        if (osmBusy || kmh < 5f) return
        val now = SystemClock.elapsedRealtime()
        val moved = dist(loc.latitude, loc.longitude, osmLat, osmLon)
        if (now - lastQueryAt < 15_000 && moved < 250) return
        if (now - lastQueryAt < 5_000) return
        lastQueryAt = now
        osmBusy = true
        val lat = loc.latitude
        val lon = loc.longitude
        val head = heading
        net.execute {
            try {
                val lim = queryOsm(lat, lon, head)
                osmLimit = lim
                osmAt = SystemClock.elapsedRealtime()
                osmLat = lat; osmLon = lon
            } catch (e: Exception) {
                Log.w(TAG, "제한속도 조회 실패", e)
            } finally {
                osmBusy = false
            }
        }
    }

    private fun queryOsm(lat: Double, lon: Double, head: Float): Int {
        val q = "[out:json][timeout:8];way(around:25,$lat,$lon)[highway][maxspeed];out tags geom;"
        val url = URL("https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode(q, "UTF-8"))
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 10_000
        conn.setRequestProperty("User-Agent", "CarMode/1.0 (personal HUD)")
        val body = try {
            conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            conn.disconnect()
        }
        val els = JSONObject(body).optJSONArray("elements") ?: return 0
        var bestScore = Double.MAX_VALUE
        var bestLimit = 0
        for (k in 0 until els.length()) {
            val el = els.getJSONObject(k)
            val limit = parseMaxspeed(el.optJSONObject("tags")?.optString("maxspeed") ?: "")
            if (limit <= 0) continue
            val geo = el.optJSONArray("geometry") ?: continue
            for (j in 0 until geo.length() - 1) {
                val a = geo.getJSONObject(j)
                val b = geo.getJSONObject(j + 1)
                val aLat = a.getDouble("lat"); val aLon = a.getDouble("lon")
                val bLat = b.getDouble("lat"); val bLon = b.getDouble("lon")
                val d = segDist(lat, lon, aLat, aLon, bLat, bLon)
                var score = d
                if (head >= 0f) {
                    val segB = bearing(aLat, aLon, bLat, bLon)
                    val ad = angleDiff(segB, head.toDouble()).let { if (it > 90) 180 - it else it }
                    score += ad * 0.5  // 방향이 다른 교차 도로는 불리하게
                }
                if (score < bestScore) { bestScore = score; bestLimit = limit }
            }
        }
        return bestLimit
    }

    private fun segDist(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        // 위도·경도를 미터 평면으로 바꿔 점-선분 거리
        val k = cos(Math.toRadians(px))
        val x1 = (ay - py) * 111_320.0 * k; val y1 = (ax - px) * 110_540.0
        val x2 = (by - py) * 111_320.0 * k; val y2 = (bx - px) * 110_540.0
        val dx = x2 - x1; val dy = y2 - y1
        val len = dx * dx + dy * dy
        val t = if (len == 0.0) 0.0 else ((-x1) * dx + (-y1) * dy) / len
        val tt = t.coerceIn(0.0, 1.0)
        val cx = x1 + tt * dx; val cy = y1 + tt * dy
        return sqrt(cx * cx + cy * cy)
    }

    private fun parseMaxspeed(s: String): Int {
        val m = Regex("""(\d+)""").find(s) ?: return 0
        val v = m.groupValues[1].toIntOrNull() ?: return 0
        return if (s.contains("mph")) (v * 1.609).toInt() else v
    }
}
