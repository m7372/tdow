package com.alameeere.download

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

data class Option(val label: String, val selector: String, val audioOnly: Boolean)

data class MediaInfo(
    val url: String,
    val title: String,
    val thumbnail: String?,
    val source: String,
    val duration: Long,
    val options: List<Option>
)

class OfflineException : Exception("offline")

object Engine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ready = CompletableDeferred<Boolean>()
    @Volatile var initError: String? = null

    fun init(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch {
            try {
                YoutubeDL.getInstance().init(app)
                FFmpeg.getInstance().init(app)
                ready.complete(true)
                autoUpdate(app)
            } catch (e: Throwable) {
                initError = e.message
                ready.complete(false)
            }
        }
    }

    suspend fun await(): Boolean = ready.await()

    private fun autoUpdate(ctx: Context) {
        val p = ctx.getSharedPreferences("engine", 0)
        val now = System.currentTimeMillis()
        if (now - p.getLong("last", 0) < 12 * 3600_000L) return
        try {
            YoutubeDL.getInstance().updateYoutubeDL(ctx, YoutubeDL.UpdateChannel.STABLE)
            p.edit().putLong("last", now).apply()
        } catch (_: Throwable) {
        }
    }

    suspend fun updateNow(ctx: Context): String = withContext(Dispatchers.IO) {
        if (!await()) throw Exception("تعذّر تشغيل محرك التنزيل")
        val st = YoutubeDL.getInstance().updateYoutubeDL(ctx.applicationContext, YoutubeDL.UpdateChannel.STABLE)
        ctx.getSharedPreferences("engine", 0).edit().putLong("last", System.currentTimeMillis()).apply()
        if (st == YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE) "المحرك محدّث لآخر إصدار" else "تم تحديث المحرك بنجاح"
    }

    fun version(ctx: Context): String =
        try { YoutubeDL.getInstance().versionName(ctx) ?: YoutubeDL.getInstance().version(ctx) ?: "" } catch (_: Throwable) { "" }

    /** Real connectivity check — the device has a network that reaches the internet. */
    fun online(ctx: Context): Boolean {
        return try {
            val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
            val n = cm.activeNetwork ?: return false
            val c = cm.getNetworkCapabilities(n) ?: return false
            c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Throwable) { true }
    }

    private val UA = "Mozilla/5.0 (Linux; Android 13; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    /** Extra options used on retries: robust networking for weak/filtered connections. */
    fun robust(req: YoutubeDLRequest, level: Int, url: String = "") {
        req.addOption("--socket-timeout", "30")
        req.addOption("--retries", "5")
        req.addOption("--extractor-retries", "3")
        if (level >= 1) {
            req.addOption("--no-check-certificates")
            req.addOption("--force-ipv4")
            // TikTok returns an empty page ("Video not available, status code 0") for a mobile
            // browser user-agent, so keep yt-dlp's own default user-agent for TikTok links.
            if (!url.contains("tiktok", true)) req.addOption("--user-agent", UA)
        }
    }

    private fun runInfo(url: String, level: Int): String {
        val req = YoutubeDLRequest(url)
        req.addOption("--dump-single-json")
        req.addOption("--no-playlist")
        req.addOption("--no-warnings")
        req.addOption("--playlist-items", "1")
        robust(req, level, url)
        return YoutubeDL.getInstance().execute(req, null, null).out
    }

    @Volatile private var updatedThisSession = false

    private fun forceUpdate(ctx: Context) {
        if (updatedThisSession) return
        updatedThisSession = true
        try {
            val st = YoutubeDL.getInstance().updateYoutubeDL(ctx, YoutubeDL.UpdateChannel.NIGHTLY)
            ctx.getSharedPreferences("engine", 0).edit().putLong("last", System.currentTimeMillis()).apply()
            if (st != null) return
        } catch (_: Throwable) {}
        try { YoutubeDL.getInstance().updateYoutubeDL(ctx, YoutubeDL.UpdateChannel.STABLE) } catch (_: Throwable) {}
    }

    suspend fun fetch(ctx: Context, url: String, onStep: (String) -> Unit = {}): MediaInfo = withContext(Dispatchers.IO) {
        if (!online(ctx)) throw OfflineException()
        if (!await()) throw Exception("تعذّر تشغيل محرك التنزيل: ${initError ?: ""}")
        var last: Throwable? = null
        var out: String? = null
        for (attempt in 0..2) {
            try {
                out = runInfo(url, if (attempt == 0) 0 else 1)
                break
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                last = e
                val l = (e.message ?: "").lowercase(Locale.ROOT)
                if (l.contains("unsupported url") || l.contains("private") || l.contains("removed")) break
                if (!online(ctx)) throw OfflineException()
                when (attempt) {
                    0 -> withContext(Dispatchers.Main) { onStep("محاولة ثانية بإعدادات اتصال أقوى…") }
                    1 -> {
                        withContext(Dispatchers.Main) { onStep("جاري تحديث محرك التنزيل وإعادة المحاولة…") }
                        forceUpdate(ctx.applicationContext)
                    }
                }
            }
        }
        val o = out ?: throw (last ?: Exception("تعذّر جلب الفيديو"))
        val start = o.indexOf('{')
        if (start < 0) throw Exception("لم يتم العثور على فيديو في هذا الرابط")
        var j = JSONObject(o.substring(start))
        if (!j.has("formats") && j.has("entries")) {
            val e = j.optJSONArray("entries")
            if (e != null && e.length() > 0) j = e.getJSONObject(0)
        }
        parse(url, j)
    }

    private fun parse(url: String, j: JSONObject): MediaInfo {
        val extractor = j.optString("extractor_key", j.optString("extractor", ""))
        val isTikTok = extractor.contains("tiktok", true) || url.contains("tiktok", true)
        var title = j.optString("title", "").ifBlank { j.optString("description", "") }
        if (title.isBlank() || title == "null" || title.startsWith("Video by", true)) {
            val d = j.optString("description", "")
            if (d.isNotBlank() && d != "null") title = d
        }
        if (title.isBlank() || title == "null") title = j.optString("id", "video")
        title = Names.clean(title)

        data class F(val id: String, val h: Int, val hasA: Boolean, val ext: String, val size: Long, val score: Double)

        val list = ArrayList<F>()
        var bestAudio = 0L
        val arr = j.optJSONArray("formats")
        if (arr != null) for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            val id = f.optString("format_id")
            val note = (f.optString("format_note") + " " + f.optString("format")).lowercase(Locale.ROOT)
            val wm = note.contains("watermark") || (isTikTok && id.startsWith("download"))
            if (wm) continue
            val vc = f.optString("vcodec", "")
            val ac = f.optString("acodec", "")
            val proto = f.optString("protocol", "")
            if (proto.contains("mhtml")) continue
            val size = if (f.has("filesize") && !f.isNull("filesize")) f.optLong("filesize")
                       else f.optLong("filesize_approx", 0)
            val h = f.optInt("height", 0)
            if (vc == "none") {
                if (ac != "none" && size > bestAudio) bestAudio = size
                continue
            }
            if (h <= 0) continue
            val ext = f.optString("ext")
            val hasA = ac.isNotEmpty() && ac != "none" && ac != "null"
            var score = f.optDouble("tbr", 0.0)
            if (score.isNaN()) score = 0.0
            if (ext == "mp4") score += 100000
            if (vc.startsWith("avc") || vc.startsWith("h264")) score += 50000
            if (hasA) score += 1000
            list.add(F(id, h, hasA, ext, size, score))
        }

        val opts = ArrayList<Option>()
        val noWm = "[format_note!*=?watermark]"
        opts.add(Option("⭐ أفضل جودة متاحة", "bv*$noWm+ba/b$noWm/bv*+ba/b", false))
        list.groupBy { it.h }.toSortedMap(compareByDescending { it }).forEach { (h, fs) ->
            val f = fs.maxByOrNull { it.score }!!
            val sel = if (f.hasA) f.id else "${f.id}+bestaudio[ext=m4a]/${f.id}+bestaudio/${f.id}"
            val total = if (f.size > 0) f.size + (if (f.hasA) 0 else bestAudio) else 0
            val tag = when {
                h >= 2160 -> " • 4K"
                h >= 1440 -> " • 2K"
                h >= 1080 -> " • Full HD"
                h >= 720 -> " • HD"
                else -> ""
            }
            val sz = if (total > 0) " • " + Names.size(total) else ""
            opts.add(Option("${h}p$tag$sz", sel, false))
        }
        opts.add(Option("🎵 صوت فقط (MP3)", "ba/b", true))

        val source = when {
            isTikTok -> "TikTok"
            extractor.contains("youtube", true) -> "YouTube"
            extractor.contains("instagram", true) -> "Instagram"
            extractor.contains("facebook", true) -> "Facebook"
            extractor.contains("twitter", true) -> "X"
            extractor.contains("snap", true) -> "Snapchat"
            else -> extractor.ifBlank { "Video" }
        }
        val thumb = j.optString("thumbnail", "").takeIf { it.startsWith("http") }
        return MediaInfo(url, title, thumb, source, j.optDouble("duration", 0.0).let { if (it.isNaN()) 0L else it.toLong() }, opts)
    }

    fun friendly(e: Throwable): String {
        if (e is OfflineException) return "الجهاز غير متصل بالإنترنت. شغّل الواي فاي أو البيانات وحاول مرة أخرى"
        val m = e.message ?: return "حدث خطأ غير متوقع"
        val l = m.lowercase(Locale.ROOT)
        val detail = (m.lines().lastOrNull { it.contains("ERROR", true) } ?: m.lines().firstOrNull { it.isNotBlank() } ?: m)
            .replace("ERROR:", "").trim().take(160)
        return when {
            l.contains("unsupported url") -> "هذا الرابط غير مدعوم"
            l.contains("private") || l.contains("login") || l.contains("sign in") || l.contains("cookies") ->
                "الفيديو خاص أو يتطلب تسجيل دخول في المنصة"
            l.contains("not available") || l.contains("removed") || l.contains("404") -> "الفيديو غير متاح أو محذوف"
            l.contains("no video") -> "لا يوجد فيديو في هذا المنشور"
            l.contains("403") || l.contains("429") || l.contains("blocked") ->
                "المنصة رفضت الطلب مؤقتاً. جرّب بعد دقيقة أو شغّل/أطفئ VPN.\n($detail)"
            l.contains("timed out") || l.contains("unable to download webpage") || l.contains("ssl") || l.contains("network") ->
                "تعذّر الوصول إلى المنصة رغم وجود الإنترنت، قد تكون محجوبة في شبكتك. جرّب شبكة أخرى أو VPN.\n($detail)"
            else -> "تعذّر التنزيل: $detail\nجرّب «تحديث المحرك» ثم أعد المحاولة."
        }
    }
}

object Names {
    fun clean(s: String): String {
        var t = s.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (t.length > 90) t = t.substring(0, 90).trim()
        return t.trim('.', ' ').ifBlank { "video" }
    }

    fun size(b: Long): String = when {
        b >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.2f GB", b / 1073741824.0)
        b >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", b / 1048576.0)
        else -> String.format(Locale.US, "%d KB", b / 1024)
    }

    fun duration(s: Long): String {
        if (s <= 0) return ""
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%d:%02d", m, sec)
    }

    fun extractUrl(text: String?): String? {
        if (text == null) return null
        val m = Regex("https?://[^\\s]+").find(text) ?: return null
        return m.value.trimEnd('.', ',', ')', '"', '\'', '»', '،')
    }
}
