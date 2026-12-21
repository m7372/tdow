package com.alameeere.download

import android.app.RecoverableSecurityException
import android.content.Intent
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.format.DateUtils
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class HistoryActivity : AppCompatActivity() {

    private lateinit var list: LinearLayout
    private lateinit var empty: View
    private lateinit var tvCount: TextView
    private var pendingDelete: HistoryItem? = null

    private val deleteLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val item = pendingDelete ?: return@registerForActivityResult
        pendingDelete = null
        if (r.resultCode == RESULT_OK) {
            if (Build.VERSION.SDK_INT == 29) deleteNow(item) else removed(item)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Themes.main(this))
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)
        list = findViewById(R.id.historyList)
        empty = findViewById(R.id.historyEmpty)
        tvCount = findViewById(R.id.tvCount)
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { History.prune(this@HistoryActivity) }
            render(items)
        }
    }

    private fun render(items: List<HistoryItem>) {
        list.removeAllViews()
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        tvCount.text = if (items.isEmpty()) "" else "${items.size} ملف"
        val inf = LayoutInflater.from(this)
        items.forEach { item ->
            val v = inf.inflate(R.layout.item_history, list, false)
            v.findViewById<TextView>(R.id.hTitle).text = item.title
            val meta = listOfNotNull(
                if (item.audio) "MP3" else "فيديو",
                if (item.size > 0) Names.size(item.size) else null,
                DateUtils.getRelativeTimeSpanString(item.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
            ).joinToString(" • ")
            v.findViewById<TextView>(R.id.hMeta).text = meta
            val thumb = v.findViewById<ImageView>(R.id.hThumb)
            val icon = v.findViewById<TextView>(R.id.hIcon)
            icon.text = if (item.audio) "🎵" else "🎬"
            loadThumb(item, thumb, icon)
            v.findViewById<View>(R.id.hMain).setOnClickListener { open(item) }
            v.findViewById<MaterialButton>(R.id.hOpen).setOnClickListener { open(item) }
            v.findViewById<MaterialButton>(R.id.hShare).setOnClickListener { share(item) }
            v.findViewById<MaterialButton>(R.id.hDelete).setOnClickListener { confirmDelete(item) }
            list.addView(v)
        }
    }

    private fun loadThumb(item: HistoryItem, iv: ImageView, icon: TextView) {
        if (item.audio) return
        lifecycleScope.launch {
            val bmp: Bitmap? = withContext(Dispatchers.IO) {
                try {
                    if (Build.VERSION.SDK_INT >= 29)
                        contentResolver.loadThumbnail(Uri.parse(item.uri), Size(320, 320), null)
                    else item.path?.let {
                        @Suppress("DEPRECATION")
                        ThumbnailUtils.createVideoThumbnail(it, MediaStore.Images.Thumbnails.MINI_KIND)
                    }
                } catch (_: Throwable) { null }
            }
            if (bmp != null) { iv.setImageBitmap(bmp); icon.visibility = View.GONE }
        }
    }

    private fun open(item: HistoryItem) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(item.uri), item.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: Throwable) {
            Toast.makeText(this, "لا يوجد تطبيق لفتح هذا الملف", Toast.LENGTH_SHORT).show()
        }
    }

    private fun share(item: HistoryItem) {
        val send = Intent(Intent.ACTION_SEND)
            .setType(item.mime)
            .putExtra(Intent.EXTRA_STREAM, Uri.parse(item.uri))
            .putExtra(Intent.EXTRA_TITLE, item.title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "مشاركة الملف"))
    }

    private fun confirmDelete(item: HistoryItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle("حذف الملف؟")
            .setMessage("سيُحذف «${item.title}» من جهازك نهائياً.")
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("حذف") { _, _ -> deleteNow(item) }
            .setNeutralButton("إزالة من السجل فقط") { _, _ -> removed(item, false) }
            .show()
    }

    private fun deleteNow(item: HistoryItem) {
        try {
            val p = item.path
            if (p != null) {
                File(p).delete()
                try { contentResolver.delete(Uri.parse(item.uri), null, null) } catch (_: Throwable) {}
            } else {
                contentResolver.delete(Uri.parse(item.uri), null, null)
            }
            removed(item)
        } catch (e: SecurityException) {
            // The file belongs to an earlier install: ask Android for permission to delete it.
            val sender = when {
                Build.VERSION.SDK_INT >= 30 ->
                    MediaStore.createDeleteRequest(contentResolver, listOf(Uri.parse(item.uri))).intentSender
                Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException ->
                    e.userAction.actionIntent.intentSender
                else -> null
            }
            if (sender != null) {
                pendingDelete = item
                deleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
            } else {
                Toast.makeText(this, "تعذّر حذف الملف", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Throwable) {
            Toast.makeText(this, "تعذّر حذف الملف", Toast.LENGTH_SHORT).show()
        }
    }

    private fun removed(item: HistoryItem, deletedFile: Boolean = true) {
        History.remove(this, item)
        Toast.makeText(this, if (deletedFile) "تم حذف الملف" else "أُزيل من السجل", Toast.LENGTH_SHORT).show()
        load()
    }
}
