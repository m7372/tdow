package com.alameeere.download

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class ShareActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Themes.share(this))
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_share)
        DownloadService.channels(this)

        findViewById<android.view.View>(R.id.shareRoot).setOnClickListener { finish() }
        findViewById<android.view.View>(R.id.btnClose).setOnClickListener { finish() }

        val panel = Panel(this, findViewById(R.id.panel)) {
            Toast.makeText(this, "⬇️ بدأ التنزيل — تابع من الإشعارات", Toast.LENGTH_SHORT).show()
            finish()
        }

        val perms = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT <= 28 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (perms.isNotEmpty()) ActivityCompat.requestPermissions(this, perms.toTypedArray(), 8)

        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        val url = Names.extractUrl(text)
        if (url == null) {
            Toast.makeText(this, "لم يتم العثور على رابط فيديو", Toast.LENGTH_SHORT).show()
            finish(); return
        }
        panel.fetch(url)
    }
}
