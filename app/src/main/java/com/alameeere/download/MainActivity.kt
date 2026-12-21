package com.alameeere.download

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var panel: Panel
    private lateinit var jobCard: MaterialCardView
    private lateinit var tvJobTitle: TextView
    private lateinit var tvJobState: TextView
    private lateinit var jobProgress: LinearProgressIndicator
    private lateinit var btnJobAction: MaterialButton
    private lateinit var tvVersion: TextView
    private var jobMuted = 0

    private val listener: (JobStatus) -> Unit = { render(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Themes.main(this))
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        DownloadService.channels(this)

        panel = Panel(this, findViewById(R.id.panel)) {
            Toast.makeText(this, "بدأ التنزيل ⬇️", Toast.LENGTH_SHORT).show()
        }
        jobCard = findViewById(R.id.jobCard)
        tvJobTitle = findViewById(R.id.tvJobTitle)
        tvJobState = findViewById(R.id.tvJobState)
        jobProgress = findViewById(R.id.jobProgress)
        btnJobAction = findViewById(R.id.btnJobAction)
        tvVersion = findViewById(R.id.tvVersion)

        val group = findViewById<MaterialButtonToggleGroup>(R.id.themeGroup)
        group.check(when (Themes.get(this)) { Themes.LIGHT -> R.id.thLight; Themes.BLACK -> R.id.thBlack; else -> R.id.thDark })
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val t = when (id) { R.id.thLight -> Themes.LIGHT; R.id.thBlack -> Themes.BLACK; else -> Themes.DARK }
            if (t != Themes.get(this)) { Themes.set(this, t); recreate() }
        }

        findViewById<MaterialButton>(R.id.btnHistory).setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnAppUpdate).setOnClickListener { Updater.check(this, true) }
        findViewById<MaterialButton>(R.id.btnEngine).setOnClickListener { b ->
            b.isEnabled = false
            Toast.makeText(this, "جاري تحديث محرك التنزيل…", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val msg = try { Engine.updateNow(this@MainActivity) } catch (e: Throwable) { "تعذّر تحديث المحرك" }
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                b.isEnabled = true
                showVersion()
            }
        }
        showVersion()
        askPermissions()
        handleIntent(intent)
        if (savedInstanceState == null) Updater.check(this, false)
    }

    private fun showVersion() {
        lifecycleScope.launch {
            Engine.await()
            val v = Engine.version(this@MainActivity)
            tvVersion.text = "الإصدار ${BuildConfig.VERSION_NAME}" + (if (v.isNotBlank()) " • المحرك $v" else "")
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        val t = i?.getStringExtra(Intent.EXTRA_TEXT) ?: i?.dataString
        Names.extractUrl(t)?.let { panel.fetch(it) }
    }

    override fun onStart() {
        super.onStart()
        DownloadBus.add(listener)
        DownloadBus.last?.let { render(it) }
    }

    override fun onStop() {
        DownloadBus.remove(listener)
        super.onStop()
    }

    private fun render(s: JobStatus) {
        jobCard.visibility = View.VISIBLE
        tvJobTitle.text = s.title
        if (jobMuted == 0) jobMuted = tvJobState.currentTextColor
        tvJobState.setTextColor(jobMuted)
        tvJobState.text = s.message
        when (s.state) {
            JobState.RUNNING -> {
                jobProgress.visibility = View.VISIBLE
                jobProgress.isIndeterminate = s.progress <= 0
                jobProgress.setProgressCompat(s.progress, true)
                btnJobAction.text = "إلغاء"
                btnJobAction.visibility = View.VISIBLE
                btnJobAction.setOnClickListener { DownloadService.cancel(this, s.id) }
            }
            JobState.PROCESSING -> {
                jobProgress.visibility = View.VISIBLE
                jobProgress.isIndeterminate = true
                btnJobAction.visibility = View.GONE
            }
            JobState.DONE -> {
                jobProgress.visibility = View.GONE
                btnJobAction.text = "فتح"
                btnJobAction.visibility = View.VISIBLE
                btnJobAction.setOnClickListener {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(s.uri, s.mime)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    } catch (_: Throwable) {
                        Toast.makeText(this, "افتح المعرض لمشاهدة الفيديو", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            JobState.ERROR, JobState.CANCELED -> {
                if (s.state == JobState.ERROR) tvJobState.setTextColor(0xFFE5484D.toInt())
                jobProgress.visibility = View.GONE
                btnJobAction.visibility = View.GONE
            }
        }
    }

    private fun askPermissions() {
        val need = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT <= 28 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (need.isNotEmpty()) ActivityCompat.requestPermissions(this, need.toTypedArray(), 7)
    }
}
