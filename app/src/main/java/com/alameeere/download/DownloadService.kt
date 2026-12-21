package com.alameeere.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class DownloadService : Service() {

    companion object {
        private const val CH = "downloads"
        private const val CH_DONE = "downloads_done"
        const val ACTION_CANCEL = "cancel"

        fun start(ctx: Context, url: String, opt: Option, name: String) = start(ctx, url, opt.selector, opt.audioOnly, name)

        fun start(ctx: Context, url: String, sel: String, audio: Boolean, name: String) {
            val i = Intent(ctx, DownloadService::class.java)
                .putExtra("url", url)
                .putExtra("sel", sel)
                .putExtra("audio", audio)
                .putExtra("name", name)
            ContextCompat.startForegroundService(ctx, i)
        }

        fun cancel(ctx: Context, id: String) {
            ctx.startService(Intent(ctx, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra("id", id))
        }

        fun channels(ctx: Context) {
            if (Build.VERSION.SDK_INT >= 26) {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(NotificationChannel(CH, "التنزيلات الجارية", NotificationManager.IMPORTANCE_LOW))
                nm.createNotificationChannel(NotificationChannel(CH_DONE, "التنزيلات المكتملة", NotificationManager.IMPORTANCE_DEFAULT))
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val active = AtomicInteger(0)
    private val canceled = HashSet<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channels(this)
        if (intent?.action == ACTION_CANCEL) {
            val id = intent.getStringExtra("id") ?: return START_NOT_STICKY
            synchronized(canceled) { canceled.add(id) }
            try { YoutubeDL.getInstance().destroyProcessById(id) } catch (_: Throwable) {}
            return START_NOT_STICKY
        }
        val url = intent?.getStringExtra("url")
        if (url == null) {
            if (active.get() == 0) stopSelf()
            return START_NOT_STICKY
        }
        val sel = intent.getStringExtra("sel") ?: "b"
        val audio = intent.getBooleanExtra("audio", false)
        val name = intent.getStringExtra("name") ?: "video"
        val id = "job" + System.currentTimeMillis()
        val nid = (System.currentTimeMillis() % 100000).toInt() + 10

        val n = progressNotif(id, name, 0, "جاري التحضير…", true)
        if (Build.VERSION.SDK_INT >= 29) startForeground(nid, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(nid, n)

        active.incrementAndGet()
        scope.launch {
            try {
                run(id, nid, url, sel, audio, name)
            } finally {
                if (active.decrementAndGet() == 0) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun progressNotif(id: String, title: String, p: Int, text: String, indeterminate: Boolean) =
        NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setColor(0xFFE6B54A.toInt())
            .setProgress(100, p, indeterminate)
            .setContentIntent(openApp())
            .addAction(0, "إلغاء", PendingIntent.getService(
                this, id.hashCode(),
                Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra("id", id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()

    private fun openApp() = PendingIntent.getActivity(
        this, 1, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun notify(nid: Int, n: android.app.Notification) {
        try { NotificationManagerCompat.from(this).notify(nid, n) } catch (_: SecurityException) {}
    }

    private fun failed(url: String, sel: String, audio: Boolean, name: String, msg: String) {
        History.dropFailed(this, url)
        History.add(this, HistoryItem(System.currentTimeMillis(), name, "", "", null, 0, audio, url,
            failed = true, error = msg, selector = sel))
    }

    private fun run(id: String, nid: Int, url: String, sel: String, audio: Boolean, name: String) {
        val dir = File(cacheDir, "dl/$id").apply { mkdirs() }
        DownloadBus.post(JobStatus(id, name, 0, JobState.RUNNING, "جاري التحضير…"))
        if (!Engine.online(this)) {
            val msg = Engine.friendly(OfflineException())
            NotificationManagerCompat.from(this).cancel(nid)
            DownloadBus.post(JobStatus(id, name, 0, JobState.ERROR, msg))
            failed(url, sel, audio, name, msg)
            dir.deleteRecursively()
            return
        }
        var lastUpdate = 0L
        try {
            val req = YoutubeDLRequest(url)
            req.addOption("-f", sel)
            req.addOption("--no-playlist")
            req.addOption("--playlist-items", "1")
            req.addOption("--no-mtime")
            req.addOption("--no-part")
            req.addOption("--newline")
            Engine.robust(req, 1, url)
            req.addOption("-o", File(dir, "media.%(ext)s").absolutePath)
            if (audio) {
                req.addOption("-x")
                req.addOption("--audio-format", "mp3")
                req.addOption("--audio-quality", "0")
            } else {
                req.addOption("--merge-output-format", "mp4")
            }
            YoutubeDL.getInstance().execute(req, id) { progress, eta, _ ->
                val now = System.currentTimeMillis()
                if (now - lastUpdate < 500) return@execute
                lastUpdate = now
                val p = progress.toInt().coerceIn(0, 100)
                val txt = if (progress >= 100f) "جاري المعالجة…" else
                    "$p%" + (if (eta > 0) " • متبقي ${Names.duration(eta)}" else "")
                notify(nid, progressNotif(id, name, p, txt, p <= 0 || progress >= 100f))
                DownloadBus.post(JobStatus(id, name, p, JobState.RUNNING, txt))
            }
            notify(nid, progressNotif(id, name, 100, "جاري الحفظ في المعرض…", true))
            DownloadBus.post(JobStatus(id, name, 100, JobState.PROCESSING, "جاري الحفظ في المعرض…"))

            val file = dir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                ?.maxByOrNull { it.length() }
                ?: throw Exception("لم يتم العثور على الملف بعد التنزيل")
            val saved = Saver.save(this, file, name, audio)
            val uri = saved.uri; val mime = saved.mime
            History.dropFailed(this, url)
            History.add(this, HistoryItem(System.currentTimeMillis(), name, uri.toString(), mime, saved.path, saved.size, audio, url))

            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            val done = NotificationCompat.Builder(this, CH_DONE)
                .setSmallIcon(R.drawable.ic_stat_download)
                .setContentTitle("✅ اكتمل التنزيل")
                .setContentText(name)
                .setColor(0xFFE6B54A.toInt())
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(this, nid, view,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .build()
            NotificationManagerCompat.from(this).cancel(nid)
            notify(nid + 200000, done)
            DownloadBus.post(JobStatus(id, name, 100, JobState.DONE, "تم الحفظ في المعرض • ${Saver.FOLDER}", uri, mime))
        } catch (e: Throwable) {
            NotificationManagerCompat.from(this).cancel(nid)
            val wasCanceled = synchronized(canceled) { canceled.remove(id) } || e is YoutubeDL.CanceledException
            if (wasCanceled) {
                DownloadBus.post(JobStatus(id, name, 0, JobState.CANCELED, "تم إلغاء التنزيل"))
            } else {
                val msg = Engine.friendly(e)
                val n = NotificationCompat.Builder(this, CH_DONE)
                    .setSmallIcon(R.drawable.ic_stat_download)
                    .setContentTitle("تعذّر التنزيل")
                    .setContentText(name)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
                    .setAutoCancel(true)
                    .setContentIntent(openApp())
                    .build()
                notify(nid + 200000, n)
                DownloadBus.post(JobStatus(id, name, 0, JobState.ERROR, msg))
                failed(url, sel, audio, name, msg)
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
