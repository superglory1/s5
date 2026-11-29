package com.myscreenchina.app.history

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists the most recently watched video URI, titles, durations, timestamps,
 * and per-video resume positions so the app automatically reopens the last watched video
 * and displays a full recent-history popup for instant resuming.
 */
class PlaybackHistoryStore(context: Context) {

    data class HistoryEntry(
        val uriString: String,
        val title: String,
        val positionMs: Long,
        val durationMs: Long,
        val lastWatchedAt: Long
    ) {
        val uri: Uri get() = Uri.parse(uriString)

        val progressPercent: Int
            get() = if (durationMs > 0L) {
                ((positionMs * 100L) / durationMs).toInt().coerceIn(0, 100)
            } else {
                0
            }
    }

    companion object {
        private const val PREF_NAME = "myscreenchina_history"
        private const val KEY_LAST_VIDEO_URI = "last_video_uri"
        private const val KEY_HISTORY_LIST = "video_history_list"
        private const val MAX_HISTORY_ENTRIES = 50
        private const val END_RESET_THRESHOLD_MS = 1500L
    }

    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun saveLastVideoUri(uri: Uri) {
        prefs.edit().putString(KEY_LAST_VIDEO_URI, uri.toString()).apply()
    }

    fun getLastVideoUri(): Uri? {
        val raw = prefs.getString(KEY_LAST_VIDEO_URI, null)
        if (raw.isNullOrBlank()) return null
        return try {
            Uri.parse(raw)
        } catch (_: Exception) {
            null
        }
    }

    fun clearLastVideoUri() {
        prefs.edit().remove(KEY_LAST_VIDEO_URI).apply()
    }

    fun recordVideoOpened(uri: Uri, title: String) {
        val uriKey = uri.toString()
        val entries = loadEntries()
        val existing = entries.firstOrNull { it.uriString == uriKey }
        entries.removeAll { it.uriString == uriKey }

        val updated = HistoryEntry(
            uriString = uriKey,
            title = title.ifBlank { existing?.title.orEmpty() },
            positionMs = existing?.positionMs ?: 0L,
            durationMs = existing?.durationMs ?: 0L,
            lastWatchedAt = System.currentTimeMillis()
        )
        entries.add(0, updated)
        persistEntries(entries, lastUri = uriKey)
    }

    fun savePosition(uri: Uri, title: String, positionMs: Long, durationMs: Long) {
        val uriKey = uri.toString()
        val entries = loadEntries()
        val existing = entries.firstOrNull { it.uriString == uriKey }
        entries.removeAll { it.uriString == uriKey }

        val effectiveDuration = if (durationMs > 0L) durationMs else (existing?.durationMs ?: 0L)
        val normalizedPos = if (effectiveDuration > 3000L && positionMs >= effectiveDuration - END_RESET_THRESHOLD_MS) {
            0L
        } else {
            positionMs.coerceAtLeast(0L)
        }

        val updated = HistoryEntry(
            uriString = uriKey,
            title = title.ifBlank { existing?.title.orEmpty() },
            positionMs = normalizedPos,
            durationMs = effectiveDuration,
            lastWatchedAt = System.currentTimeMillis()
        )
        entries.add(0, updated)
        persistEntries(entries, lastUri = uriKey)
    }

    fun getSavedPosition(uri: Uri): Long {
        val uriKey = uri.toString()
        return loadEntries().firstOrNull { it.uriString == uriKey }?.positionMs ?: 0L
    }

    fun getHistoryList(): List<HistoryEntry> = loadEntries()

    fun removeEntry(uriString: String) {
        val entries = loadEntries()
        entries.removeAll { it.uriString == uriString }
        val currentLast = prefs.getString(KEY_LAST_VIDEO_URI, null)
        val nextLast = if (currentLast == uriString) {
            entries.firstOrNull()?.uriString
        } else {
            currentLast
        }
        persistEntries(entries, lastUri = nextLast)
    }

    fun clearAll() {
        prefs.edit()
            .remove(KEY_LAST_VIDEO_URI)
            .remove(KEY_HISTORY_LIST)
            .apply()
    }

    private fun persistEntries(entries: MutableList<HistoryEntry>, lastUri: String?) {
        while (entries.size > MAX_HISTORY_ENTRIES) {
            entries.removeAt(entries.lastIndex)
        }
        val arr = JSONArray()
        for (entry in entries) {
            arr.put(
                JSONObject().apply {
                    put("uri", entry.uriString)
                    put("title", entry.title)
                    put("pos", entry.positionMs)
                    put("dur", entry.durationMs)
                    put("at", entry.lastWatchedAt)
                }
            )
        }
        val editor = prefs.edit().putString(KEY_HISTORY_LIST, arr.toString())
        if (lastUri.isNullOrBlank()) {
            editor.remove(KEY_LAST_VIDEO_URI)
        } else {
            editor.putString(KEY_LAST_VIDEO_URI, lastUri)
        }
        editor.apply()
    }

    private fun loadEntries(): MutableList<HistoryEntry> {
        val result = mutableListOf<HistoryEntry>()
        val raw = prefs.getString(KEY_HISTORY_LIST, null) ?: return result
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val uri = obj.optString("uri", "")
                if (uri.isBlank()) continue
                val title = obj.optString("title", "")
                val pos = obj.optLong("pos", 0L).coerceAtLeast(0L)
                val dur = obj.optLong("dur", 0L).coerceAtLeast(0L)
                val at = obj.optLong("at", 0L).coerceAtLeast(0L)
                result.add(HistoryEntry(uri, title, pos, dur, at))
            }
        } catch (_: Exception) {
        }
        return result
    }
}
