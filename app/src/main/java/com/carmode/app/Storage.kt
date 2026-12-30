package com.carmode.app

import android.content.Context
import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 블랙박스 파일 관리. 일반 영상은 용량이 차면 오래된 것부터 지우고, 이벤트 영상은 지우지 않습니다. */
object Storage {
    private const val MIN_FREE = 2L * 1024 * 1024 * 1024  // 기기에 최소 2GB는 남김

    fun root(c: Context): File =
        File(c.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: c.filesDir, "CarMode")

    fun normalDir(c: Context): File = File(root(c), "normal").apply { mkdirs() }
    fun eventDir(c: Context): File = File(root(c), "event").apply { mkdirs() }

    private fun stamp(ms: Long) = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(ms))

    fun newSegmentFile(c: Context): File = File(normalDir(c), "REC_${stamp(System.currentTimeMillis())}.mp4")

    fun isEvent(c: Context, f: File) = f.parentFile?.name == eventDir(c).name

    /** 이벤트로 보관 (자동 삭제 안 됨) */
    fun lock(c: Context, f: File): Boolean {
        if (!f.exists() || isEvent(c, f)) return false
        return f.renameTo(File(eventDir(c), "EVT_" + f.name.removePrefix("REC_")))
    }

    fun unlock(c: Context, f: File): Boolean {
        if (!f.exists() || !isEvent(c, f)) return false
        return f.renameTo(File(normalDir(c), "REC_" + f.name.removePrefix("EVT_")))
    }

    fun cleanup(c: Context, capBytes: Long) {
        val dir = normalDir(c)
        val files = dir.listFiles()?.filter { it.name.endsWith(".mp4") }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= capBytes && dir.usableSpace > MIN_FREE) break
            total -= f.length()
            f.delete()
        }
    }

    /** 이벤트 먼저, 각각 최신순 */
    fun list(c: Context): List<File> {
        val ev = eventDir(c).listFiles()?.filter { it.name.endsWith(".mp4") }?.sortedByDescending { it.lastModified() }.orEmpty()
        val nm = normalDir(c).listFiles()?.filter { it.name.endsWith(".mp4") }?.sortedByDescending { it.lastModified() }.orEmpty()
        return ev + nm
    }

    fun label(c: Context, f: File): String {
        val kind = if (isEvent(c, f)) "⚠ 이벤트" else "일반"
        val time = SimpleDateFormat("M/d HH:mm:ss", Locale.KOREA).format(Date(f.lastModified()))
        val mb = f.length() / (1024 * 1024)
        return "$kind · $time · ${mb}MB"
    }

    fun usedText(c: Context): String {
        val n = normalDir(c).listFiles()?.sumOf { it.length() } ?: 0L
        val e = eventDir(c).listFiles()?.sumOf { it.length() } ?: 0L
        fun gb(b: Long) = String.format(Locale.US, "%.1fGB", b / 1024.0 / 1024.0 / 1024.0)
        return "일반 ${gb(n)} · 이벤트 ${gb(e)}"
    }
}
