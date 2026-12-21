package com.alameeere.download

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** In-app player for downloaded videos and audio. */
@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    companion object {
        private const val SEEK_MS = 10_000L

        fun intent(ctx: Context, uri: Uri, mime: String?, title: String?): Intent =
            Intent(ctx, PlayerActivity::class.java)
                .setDataAndType(uri, mime ?: "video/*")
                .putExtra("title", title ?: "")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        fun open(ctx: Context, uri: Uri, mime: String?, title: String?) {
            try {
                ctx.startActivity(intent(ctx, uri, mime, title))
            } catch (_: Throwable) {
                Toast.makeText(ctx, "تعذّر فتح المشغل", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private lateinit var topBar: View
    private lateinit var tvSeek: TextView
    private lateinit var uri: Uri
    private var mime: String = "video/*"
    private var title: String = ""
    private var speed = 1f
    private var landscape = false
    private val prefs by lazy { getSharedPreferences("player", 0) }
    private val hideSeek = Runnable { tvSeek.visibility = View.GONE }

    private val gestures by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val p = player ?: return false
                val w = view.width.takeIf { it > 0 } ?: return false
                val forward = e.x > w / 2f
                val dur = p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
                val to = (p.currentPosition + if (forward) SEEK_MS else -SEEK_MS).coerceIn(0, dur)
                p.seekTo(to)
                tvSeek.text = if (forward) "+10 ثوانٍ ⏩" else "⏪ -10 ثوانٍ"
                tvSeek.visibility = View.VISIBLE
                tvSeek.removeCallbacks(hideSeek)
                tvSeek.postDelayed(hideSeek, 700)
                return true
            }
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent?.data
        if (data == null) { finish(); return }
        uri = data
        mime = intent.type ?: "video/*"
        title = intent.getStringExtra("title").orEmpty()

        setContentView(R.layout.activity_player)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        view = findViewById(R.id.playerView)
        topBar = findViewById(R.id.playerTop)
        tvSeek = findViewById(R.id.tvSeek)
        findViewById<TextView>(R.id.playerTitle).text = title
        findViewById<View>(R.id.btnPlayerBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnSpeed).setOnClickListener { pickSpeed() }
        findViewById<View>(R.id.btnPlayerShare).setOnClickListener { share() }
        findViewById<View>(R.id.btnExternal).setOnClickListener { openExternal() }

        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            topBar.visibility = v
        })
        view.setFullscreenButtonClickListener { full -> setLandscape(full) }
        view.defaultArtwork = ContextCompat.getDrawable(this, R.drawable.logo)
        view.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)

        speed = savedInstanceState?.getFloat("speed", 1f) ?: 1f
        hideSystemBars()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::view.isInitialized && player != null) gestures.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onStart() {
        super.onStart()
        if (::uri.isInitialized) initPlayer()
    }

    override fun onStop() {
        releasePlayer()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putFloat("speed", speed)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        hideSystemBars()
    }

    private fun initPlayer() {
        if (player != null) return
        val p = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(SEEK_MS)
            .setSeekForwardIncrementMs(SEEK_MS)
            .build()
        player = p
        view.player = p
        val item = MediaItem.Builder()
            .setUri(uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
            .build()
        p.setMediaItem(item)
        val saved = prefs.getLong(key(), 0L)
        if (saved > 0) p.seekTo(saved)
        p.playbackParameters = PlaybackParameters(speed)
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                MaterialAlertDialogBuilder(this@PlayerActivity)
                    .setTitle("تعذّر تشغيل الملف")
                    .setMessage("قد يكون الملف محذوفاً أو بصيغة غير مدعومة.\n(${error.errorCodeName})")
                    .setNegativeButton("إغلاق") { _, _ -> finish() }
                    .setPositiveButton("فتح بتطبيق آخر") { _, _ -> openExternal() }
                    .show()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) prefs.edit().remove(key()).apply()
            }
        })
        p.playWhenReady = true
        p.prepare()
    }

    private fun releasePlayer() {
        val p = player ?: return
        val pos = p.currentPosition
        val dur = p.duration
        // Remember where the user stopped, unless they were at the very start or end.
        if (pos > 3000 && (dur <= 0 || pos < dur - 3000)) prefs.edit().putLong(key(), pos).apply()
        else prefs.edit().remove(key()).apply()
        view.player = null
        p.release()
        player = null
    }

    private fun key() = "pos_" + uri.toString().hashCode()

    private fun setLandscape(on: Boolean) {
        landscape = on
        requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                               else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    private fun hideSystemBars() {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun pickSpeed() {
        val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        val labels = speeds.map { if (it == 1f) "عادي (1x)" else "${it}x" }.toTypedArray()
        val cur = speeds.indexOfFirst { it == speed }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("سرعة التشغيل")
            .setSingleChoiceItems(labels, cur) { d, i ->
                speed = speeds[i]
                player?.playbackParameters = PlaybackParameters(speed)
                findViewById<TextView>(R.id.btnSpeed).text = if (speed == 1f) "1x" else "${speed}x"
                d.dismiss()
            }
            .show()
    }

    private fun share() {
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TITLE, title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "مشاركة الملف"))
    }

    private fun openExternal() {
        try {
            val v = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(v, "فتح بواسطة"))
        } catch (_: Throwable) {
            Toast.makeText(this, "لا يوجد تطبيق آخر لفتح هذا الملف", Toast.LENGTH_SHORT).show()
        }
    }
}
