package com.alameeere.download

import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

enum class JobState { RUNNING, PROCESSING, DONE, ERROR, CANCELED }

data class JobStatus(
    val id: String,
    val title: String,
    val progress: Int,
    val state: JobState,
    val message: String,
    val uri: Uri? = null,
    val mime: String? = null
)

object DownloadBus {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(JobStatus) -> Unit>()
    @Volatile var last: JobStatus? = null

    fun add(l: (JobStatus) -> Unit) { listeners.add(l) }
    fun remove(l: (JobStatus) -> Unit) { listeners.remove(l) }

    fun post(s: JobStatus) {
        last = s
        main.post { listeners.forEach { it(s) } }
    }
}
