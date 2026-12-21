package com.alameeere.download

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class HistoryItem(
    val time: Long,
    val title: String,
    val uri: String,
    val mime: String,
    val path: String?,
    val size: Long,
    val audio: Boolean,
    val source: String,
    val failed: Boolean = false,
    val error: String = "",
    val selector: String = ""
)

object History {
    private const val KEY = "items"
    private const val MAX = 300

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("history", 0)

    @Synchronized
    fun all(ctx: Context): MutableList<HistoryItem> {
        val out = ArrayList<HistoryItem>()
        val arr = try { JSONArray(prefs(ctx).getString(KEY, "[]")) } catch (_: Throwable) { JSONArray() }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(HistoryItem(
                o.optLong("t"), o.optString("title"), o.optString("uri"), o.optString("mime"),
                o.optString("path").ifBlank { null }, o.optLong("size"), o.optBoolean("audio"), o.optString("src"),
                o.optBoolean("failed"), o.optString("err"), o.optString("sel")
            ))
        }
        return out
    }

    @Synchronized
    private fun write(ctx: Context, list: List<HistoryItem>) {
        val arr = JSONArray()
        list.take(MAX).forEach {
            arr.put(JSONObject().put("t", it.time).put("title", it.title).put("uri", it.uri).put("mime", it.mime)
                .put("path", it.path ?: "").put("size", it.size).put("audio", it.audio).put("src", it.source)
                .put("failed", it.failed).put("err", it.error).put("sel", it.selector))
        }
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
    }

    @Synchronized
    fun add(ctx: Context, item: HistoryItem) {
        val l = all(ctx); l.add(0, item); write(ctx, l)
    }

    /** A failed attempt for the same link is replaced by the newest result. */
    @Synchronized
    fun dropFailed(ctx: Context, url: String) {
        write(ctx, all(ctx).filterNot { it.failed && it.source == url })
    }

    @Synchronized
    fun remove(ctx: Context, item: HistoryItem) {
        write(ctx, all(ctx).filterNot { it.uri == item.uri && it.time == item.time })
    }

    /** Whether the downloaded file still exists on the device (user may have deleted it from the gallery). */
    fun exists(ctx: Context, item: HistoryItem): Boolean {
        item.path?.let { return File(it).exists() }
        return try {
            ctx.contentResolver.query(Uri.parse(item.uri), arrayOf(MediaStore.MediaColumns._ID), null, null, null)
                ?.use { it.moveToFirst() } ?: false
        } catch (_: Throwable) { false }
    }

    /** Drops entries whose files were deleted outside the app. */
    fun prune(ctx: Context): List<HistoryItem> {
        val l = all(ctx)
        val keep = l.filter { it.failed || exists(ctx, it) }
        if (keep.size != l.size) write(ctx, keep)
        return keep
    }
}
