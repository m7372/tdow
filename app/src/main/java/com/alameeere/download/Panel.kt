package com.alameeere.download

import android.content.ClipboardManager
import android.graphics.BitmapFactory
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

class Panel(
    private val act: AppCompatActivity,
    root: View,
    private val onStarted: () -> Unit
) {
    val etUrl: TextInputEditText = root.findViewById(R.id.etUrl)
    private val btnFetch: MaterialButton = root.findViewById(R.id.btnFetch)
    private val btnPaste: MaterialButton = root.findViewById(R.id.btnPaste)
    private val fetchProgress: LinearProgressIndicator = root.findViewById(R.id.fetchProgress)
    private val tvStatus: TextView = root.findViewById(R.id.tvStatus)
    private val resultCard: MaterialCardView = root.findViewById(R.id.resultCard)
    private val ivThumb: ImageView = root.findViewById(R.id.ivThumb)
    private val tvSource: TextView = root.findViewById(R.id.tvSource)
    private val tvDuration: TextView = root.findViewById(R.id.tvDuration)
    private val etTitle: TextInputEditText = root.findViewById(R.id.etTitle)
    private val rg: RadioGroup = root.findViewById(R.id.rgQuality)
    private val btnDownload: MaterialButton = root.findViewById(R.id.btnDownload)

    private val mutedColor = tvStatus.currentTextColor
    private var info: MediaInfo? = null
    private var job: Job? = null

    init {
        btnPaste.setOnClickListener { paste() }
        btnFetch.setOnClickListener { fetch() }
        btnDownload.setOnClickListener { download() }
        etUrl.setOnEditorActionListener { _, a, _ ->
            if (a == EditorInfo.IME_ACTION_GO || a == EditorInfo.IME_ACTION_DONE) { fetch(); true } else false
        }
    }

    fun paste() {
        val cm = act.getSystemService(ClipboardManager::class.java)
        val t = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(act)?.toString()
        val u = Names.extractUrl(t)
        if (u == null) { status("لا يوجد رابط في الحافظة", true); return }
        etUrl.setText(u)
        fetch()
    }

    fun fetch(raw: String? = null) {
        val url = Names.extractUrl(raw ?: etUrl.text?.toString())
        if (url == null) { status("الصق رابط فيديو صحيح", true); return }
        etUrl.setText(url)
        hideKeyboard()
        job?.cancel()
        resultCard.visibility = View.GONE
        fetchProgress.visibility = View.VISIBLE
        btnFetch.isEnabled = false
        status("جاري جلب الفيديو والجودات…", false)
        job = act.lifecycleScope.launch {
            try {
                val i = Engine.fetch(act, url) { status(it, false) }
                info = i
                show(i)
                status(null, false)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                status(Engine.friendly(e), true)
            } finally {
                fetchProgress.visibility = View.GONE
                btnFetch.isEnabled = true
            }
        }
    }

    private fun show(i: MediaInfo) {
        etTitle.setText(i.title)
        tvSource.text = i.source
        val d = Names.duration(i.duration)
        tvDuration.text = d
        tvDuration.visibility = if (d.isEmpty()) View.GONE else View.VISIBLE
        rg.removeAllViews()
        val inf = LayoutInflater.from(act)
        i.options.forEachIndexed { idx, o ->
            val rb = inf.inflate(R.layout.item_quality, rg, false) as MaterialRadioButton
            rb.id = View.generateViewId()
            rb.text = o.label
            rb.tag = idx
            rg.addView(rb)
            if (idx == 0) rb.isChecked = true
        }
        ivThumb.setImageDrawable(null)
        resultCard.visibility = View.VISIBLE
        i.thumbnail?.let { t ->
            act.lifecycleScope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    try {
                        val c = URL(t).openConnection() as HttpURLConnection
                        c.connectTimeout = 10000; c.readTimeout = 15000
                        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12)")
                        c.inputStream.use { s ->
                            val bytes = s.readBytes()
                            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                            var sample = 1
                            while (o.outWidth / sample > 1280) sample *= 2
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                        }
                    } catch (_: Throwable) { null }
                }
                if (bmp != null && info === i) ivThumb.setImageBitmap(bmp)
            }
        }
    }

    private fun download() {
        val i = info ?: return
        val checked = rg.findViewById<View>(rg.checkedRadioButtonId)
        val idx = (checked?.tag as? Int) ?: 0
        val opt = i.options[idx]
        val name = Names.clean(etTitle.text?.toString().orEmpty().ifBlank { i.title })
        DownloadService.start(act, i.url, opt, name)
        onStarted()
    }

    private fun status(msg: String?, error: Boolean = false) {
        if (msg == null) { tvStatus.visibility = View.GONE; return }
        tvStatus.visibility = View.VISIBLE
        tvStatus.text = msg
        tvStatus.setTextColor(if (error) 0xFFE5484D.toInt() else mutedColor)
    }

    private fun hideKeyboard() {
        act.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(etUrl.windowToken, 0)
    }
}
