package com.carmode.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/** 블랙박스 녹화 목록: 재생, 공유, 갤러리로 저장, 이벤트 보관/해제, 삭제 */
class RecordingsActivity : Activity() {

    private lateinit var list: ListView
    private var files: List<File> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list = ListView(this)
        setContentView(list)
        list.setOnItemClickListener { _, _, pos, _ -> if (pos < files.size) menu(files[pos]) }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        files = Storage.list(this)
        val labels = if (files.isEmpty()) listOf("녹화된 영상이 없어요") else files.map { Storage.label(this, it) }
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        title = "녹화 ${files.size}개 · ${Storage.usedText(this)}"
    }

    private fun menu(f: File) {
        val event = Storage.isEvent(this, f)
        val items = arrayOf("재생", "공유", "갤러리에 저장", if (event) "일반 영상으로 풀기" else "이벤트로 보관", "삭제")
        AlertDialog.Builder(this)
            .setTitle(Storage.label(this, f))
            .setItems(items) { _, which ->
                when (which) {
                    0 -> play(f)
                    1 -> share(f)
                    2 -> toGallery(f)
                    3 -> {
                        if (event) Storage.unlock(this, f) else Storage.lock(this, f)
                        load()
                    }
                    4 -> confirmDelete(f)
                }
            }
            .show()
    }

    private fun uri(f: File): Uri = FileProvider.getUriForFile(this, "$packageName.files", f)

    private fun play(f: File) {
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri(f), "video/mp4")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (e: Exception) {
            toast("영상을 열 앱이 없어요")
        }
    }

    private fun share(f: File) {
        try {
            val i = Intent(Intent.ACTION_SEND)
                .setType("video/mp4")
                .putExtra(Intent.EXTRA_STREAM, uri(f))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, "영상 공유"))
        } catch (e: Exception) {
            toast("공유할 수 없어요")
        }
    }

    private fun toGallery(f: File) {
        if (Build.VERSION.SDK_INT < 29) {
            toast("이 안드로이드 버전에서는 '공유'로 저장해 주세요")
            return
        }
        toast("갤러리로 복사 중…")
        Thread {
            val ok = try {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, f.name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/CarMode")
                }
                val dst = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                if (dst == null) false else {
                    contentResolver.openOutputStream(dst)?.use { out -> f.inputStream().use { it.copyTo(out) } }
                    true
                }
            } catch (e: Exception) {
                false
            }
            runOnUiThread { toast(if (ok) "갤러리의 Movies/CarMode에 저장했어요" else "저장하지 못했어요") }
        }.start()
    }

    private fun confirmDelete(f: File) {
        AlertDialog.Builder(this)
            .setMessage("이 영상을 지울까요? 되돌릴 수 없어요.\n${Storage.label(this, f)}")
            .setPositiveButton("삭제") { _, _ ->
                f.delete()
                load()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
