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

    private val busListener: (JobStatus) -> Unit = {
        if (it.state == JobState.DONE || it.state == JobState.ERROR) load()
    }

    override fun onResume() {
        super.onResume()
        DownloadBus.add(busListener)
        load()
    }

    override fun onPause() {
        DownloadBus.remove(busListener)
        super.onPause()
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
            val metaTv = v.findViewById<TextView>(R.id.hMeta)
            metaTv.text = meta
            val btnOpen = v.findViewById<MaterialButton>(R.id.hOpen)
            val btnShare = v.findViewById<MaterialButton>(R.id.hShare)
            val btnRetry = v.findViewById<MaterialButton>(R.id.hRetry)
            if (item.failed) {
                metaTv.text = "⚠️ فشل التنزيل • " + DateUtils.getRelativeTimeSpanString(item.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                metaTv.setTextColor(0xFFE5484D.toInt())
                v.findViewById<TextView>(R.id.hError).apply { text = item.error; visibility = View.VISIBLE }
                btnOpen.visibility = View.GONE
                btnShare.visibility = View.GONE
                btnRetry.visibility = View.VISIBLE
                btnRetry.setOnClickListener { retry(item, btnRetry) }
                v.findViewById<MaterialButton>(R.id.hDelete).text = "🗑 إزالة"
            }
            val thumb = v.findViewById<ImageView>(R.id.hThumb)
            val icon = v.findViewById<TextView>(R.id.hIcon)
            icon.text = if (item.audio) "🎵" else "🎬"
            loadThumb(item, thumb, icon)
            v.findViewById<View>(R.id.hMain).setOnClickListener { if (item.failed) retry(item, btnRetry) else open(item) }
            btnOpen.setOnClickListener { open(item) }
            btnShare.setOnClickListener { share(item) }
            v.findViewById<MaterialButton>(R.id.hDelete).setOnClickListener { confirmDelete(item) }
            list.addView(v)
        }
    }

    private fun retry(item: HistoryItem, b: MaterialButton) {
        if (!Engine.online(this)) {
            Toast.makeText(this, Engine.friendly(OfflineException()), Toast.LENGTH_LONG).show()
            return
        }
        b.isEnabled = false
        b.text = "جاري التنزيل…"
        History.remove(this, item)
        DownloadService.start(this, item.source, item.selector.ifBlank { "b" }, item.audio, item.title)
        Toast.makeText(this, "⬇️ أُعيد التنزيل — تابع من الإشعارات", Toast.LENGTH_SHORT).show()
        list.postDelayed({ load() }, 600)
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
        if (item.failed) { removed(item, false); return }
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
