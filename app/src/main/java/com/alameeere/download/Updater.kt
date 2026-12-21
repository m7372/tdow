package com.alameeere.download

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object Updater {
    private const val API = "https://api.github.com/repos/m7372/tdow/releases/latest"

    data class Release(val code: Int, val url: String, val notes: String)

    private fun latest(): Release? {
        val c = URL(API).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        if (c.responseCode != 200) return null
        val j = JSONObject(c.inputStream.bufferedReader().readText())
        val code = j.optString("tag_name").filter { it.isDigit() }.toIntOrNull() ?: return null
        val assets = j.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk"))
                return Release(code, a.optString("browser_download_url"), j.optString("body", ""))
        }
        return null
    }

    fun check(act: AppCompatActivity, manual: Boolean) {
        act.lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { try { latest() } catch (_: Throwable) { null } }
            if (act.isFinishing) return@launch
            if (r == null) {
                if (manual) Toast.makeText(act, "تعذّر التحقق من التحديثات", Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (r.code <= BuildConfig.VERSION_CODE) {
                if (manual) Toast.makeText(act, "أنت تستخدم آخر إصدار ✅", Toast.LENGTH_SHORT).show()
                return@launch
            }
            MaterialAlertDialogBuilder(act)
                .setTitle("تحديث جديد متوفر")
                .setMessage("الإصدار 1.${r.code} جاهز. سيتم تنزيله وتثبيته من داخل التطبيق.")
                .setPositiveButton("تحديث الآن") { _, _ -> download(act, r) }
                .setNegativeButton("لاحقاً", null)
                .show()
        }
    }

    private fun download(act: AppCompatActivity, r: Release) {
        val bar = LinearProgressIndicator(act).apply { max = 100; isIndeterminate = true; setPadding(60, 40, 60, 20) }
        val dlg: AlertDialog = MaterialAlertDialogBuilder(act)
            .setTitle("جاري تنزيل التحديث…").setView(bar).setCancelable(false).show()
        act.lifecycleScope.launch {
            val file = File(act.cacheDir, "update.apk")
            val ok = withContext(Dispatchers.IO) {
                try {
                    var url = r.url
                    var c = URL(url).openConnection() as HttpURLConnection
                    var hops = 0
                    while (hops < 6) {
                        c.instanceFollowRedirects = false
                        c.connectTimeout = 15000; c.readTimeout = 30000
                        if (c.responseCode !in 300..399) break
                        url = c.getHeaderField("Location") ?: break
                        c = URL(url).openConnection() as HttpURLConnection
                        hops++
                    }
                    val total = c.contentLengthLong
                    c.inputStream.use { inp ->
                        file.outputStream().use { out ->
                            val buf = ByteArray(1 shl 16); var read = 0L; var n: Int; var lastP = -1
                            while (inp.read(buf).also { n = it } >= 0) {
                                out.write(buf, 0, n); read += n
                                if (total > 0) {
                                    val p = (read * 100 / total).toInt()
                                    if (p != lastP) lastP = p else continue
                                    withContext(Dispatchers.Main) { bar.isIndeterminate = false; bar.progress = p }
                                }
                            }
                        }
                    }
                    true
                } catch (_: Throwable) { false }
            }
            dlg.dismiss()
            if (!ok) { Toast.makeText(act, "فشل تنزيل التحديث", Toast.LENGTH_LONG).show(); return@launch }
            install(act, file)
        }
    }

    fun install(act: Activity, file: File) {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(act, "اسمح بتثبيت التطبيقات ثم اضغط تحديث مرة أخرى", Toast.LENGTH_LONG).show()
            act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.packageName)))
            return
        }
        val uri = FileProvider.getUriForFile(act, act.packageName + ".files", file)
        act.startActivity(Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
