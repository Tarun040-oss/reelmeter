package com.reelmeter.local

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class Platform(val key: String, val shortLabel: String, val displayName: String) {
    SHORTS("shorts", "Shorts", "YouTube Shorts"),
    REELS("reels", "Reels", "Instagram Reels")
}

data class DailyCount(
    val date: String,
    val shorts: Int,
    val reels: Int
) {
    val total: Int get() = shorts + reels
}

data class BubblePosition(
    val x: Int,
    val y: Int,
    val hasCustomPosition: Boolean
)

/**
 * Strictly local, app-private persistence layer.
 * Zero network calls, zero screen text stored — only daily integer counters
 * and the user's preferred floating bubble coordinates.
 */
class CountStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun todayKey(): String = synchronized(dateFormat) { dateFormat.format(Date()) }

    fun getTodayCount(): DailyCount = getCountForDate(todayKey())

    fun getCountForDate(dateKey: String): DailyCount {
        val root = readHistoryJson()
        val entry = root.optJSONObject(dateKey) ?: return DailyCount(dateKey, 0, 0)
        return DailyCount(
            date = dateKey,
            shorts = entry.optInt(Platform.SHORTS.key, 0).coerceAtLeast(0),
            reels = entry.optInt(Platform.REELS.key, 0).coerceAtLeast(0)
        )
    }

    fun increment(platform: Platform, delta: Int = 1): DailyCount {
        val today = todayKey()
        val root = readHistoryJson()
        val entry = root.optJSONObject(today) ?: JSONObject()
        val updated = (entry.optInt(platform.key, 0) + delta).coerceAtLeast(0)
        entry.put(platform.key, updated)
        root.put(today, entry)
        pruneToSevenDays(root)
        prefs.edit().putString(KEY_HISTORY, root.toString()).apply()
        return DailyCount(
            date = today,
            shorts = entry.optInt(Platform.SHORTS.key, 0).coerceAtLeast(0),
            reels = entry.optInt(Platform.REELS.key, 0).coerceAtLeast(0)
        )
    }

    fun resetToday(): DailyCount {
        val today = todayKey()
        val root = readHistoryJson()
        root.remove(today)
        prefs.edit().putString(KEY_HISTORY, root.toString()).apply()
        return DailyCount(today, 0, 0)
    }

    fun clearAllHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    fun getLastSevenDays(): List<DailyCount> {
        val root = readHistoryJson()
        val cal = Calendar.getInstance()
        val items = mutableListOf<DailyCount>()
        cal.add(Calendar.DAY_OF_YEAR, -6)
        for (i in 0..6) {
            val key = synchronized(dateFormat) { dateFormat.format(cal.time) }
            val entry = root.optJSONObject(key)
            items.add(
                DailyCount(
                    date = key,
                    shorts = entry?.optInt(Platform.SHORTS.key, 0)?.coerceAtLeast(0) ?: 0,
                    reels = entry?.optInt(Platform.REELS.key, 0)?.coerceAtLeast(0) ?: 0
                )
            )
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return items
    }

    fun getBubblePosition(): BubblePosition {
        val hasCustom = prefs.getBoolean(KEY_HAS_POS, false)
        return BubblePosition(
            x = prefs.getInt(KEY_BUBBLE_X, 0),
            y = prefs.getInt(KEY_BUBBLE_Y, 0),
            hasCustomPosition = hasCustom
        )
    }

    fun saveBubblePosition(x: Int, y: Int) {
        prefs.edit()
            .putInt(KEY_BUBBLE_X, x)
            .putInt(KEY_BUBBLE_Y, y)
            .putBoolean(KEY_HAS_POS, true)
            .apply()
    }

    fun resetBubblePosition() {
        prefs.edit()
            .remove(KEY_BUBBLE_X)
            .remove(KEY_BUBBLE_Y)
            .putBoolean(KEY_HAS_POS, false)
            .apply()
    }

    fun registerChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    fun isSnapToEdgeEnabled(): Boolean = prefs.getBoolean(KEY_SNAP_TO_EDGE, false)

    fun setSnapToEdgeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SNAP_TO_EDGE, enabled).apply()
    }

    fun isAutoHideEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_HIDE, true)

    fun setAutoHideEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_HIDE, enabled).apply()
    }

    private fun readHistoryJson(): JSONObject {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun pruneToSevenDays(root: JSONObject) {
        val cal = Calendar.getInstance()
        val keep = mutableSetOf<String>()
        for (i in 0..6) {
            keep.add(synchronized(dateFormat) { dateFormat.format(cal.time) })
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        val toRemove = mutableListOf<String>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k !in keep) toRemove.add(k)
        }
        toRemove.forEach { root.remove(it) }
    }

    companion object {
        const val PREFS_NAME = "reelmeter_private_store"
        const val KEY_HISTORY = "daily_history_json"
        const val KEY_BUBBLE_X = "bubble_pos_x"
        const val KEY_BUBBLE_Y = "bubble_pos_y"
        const val KEY_HAS_POS = "bubble_has_custom_pos"
        const val KEY_SNAP_TO_EDGE = "bubble_snap_to_edge"
        const val KEY_AUTO_HIDE = "bubble_auto_hide"
    }
}
