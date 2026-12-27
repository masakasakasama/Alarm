package com.galaxyalarm.automation

import android.content.Context
import android.os.SystemClock

/** URL, switches and the last result of the direct sync. */
object RomancecarDirectSyncSettings {
    private const val PREFERENCES = "romancecar_direct_sync"
    private const val URL = "script_url"
    private const val LAST_OK = "last_success"
    private const val LAST_ERROR = "last_error"
    private const val LAST_COUNT = "last_count"
    private const val LAST_NOTE = "last_note"
    private const val LAST_ACK_SENT = "last_ack_sent"
    private const val INSTANT_SYNC_ENABLED = "instant_sync_enabled"
    private const val LAST_NOTIFICATION_SYNC = "last_notification_sync_elapsed"
    private const val NOTIFICATION_DEBOUNCE_MS = 25_000L

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun readUrl(context: Context): String = prefs(context).getString(URL, "").orEmpty()

    fun isInstantSyncEnabled(context: Context): Boolean =
        prefs(context).getBoolean(INSTANT_SYNC_ENABLED, false)

    fun setInstantSyncEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(INSTANT_SYNC_ENABLED, enabled).apply()
    }

    /**
     * Ignore duplicate/summary Gmail notification updates for 25 seconds.
     * The existing 15-minute WorkManager sync remains an independent fallback.
     * elapsedRealtime avoids wall-clock changes; reset-on-reboot is handled.
     */
    fun claimNotificationSync(context: Context): Boolean = synchronized(this) {
        val preferences = prefs(context)
        val now = SystemClock.elapsedRealtime()
        val previous = preferences.getLong(LAST_NOTIFICATION_SYNC, -1L)
        if (previous >= 0 && now >= previous && now - previous < NOTIFICATION_DEBOUNCE_MS) {
            return@synchronized false
        }
        preferences.edit().putLong(LAST_NOTIFICATION_SYNC, now).apply()
        true
    }

    fun validUrl(value: String): Boolean =
        Regex("^https://script\\.google\\.com/macros/s/[A-Za-z0-9_-]+/exec$").matches(value)

    fun saveUrl(context: Context, value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isNotEmpty() && !validUrl(trimmed)) return false
        prefs(context).edit().putString(URL, trimmed).apply()
        return true
    }

    fun recordSuccess(context: Context, count: Int, note: String? = null) {
        prefs(context).edit()
            .putLong(LAST_OK, System.currentTimeMillis())
            .putInt(LAST_COUNT, count)
            .apply { if (note == null) remove(LAST_NOTE) else putString(LAST_NOTE, note) }
            .remove(LAST_ERROR).apply()
    }

    fun ackAlreadySent(context: Context, acks: List<String>): Boolean =
        prefs(context).getString(LAST_ACK_SENT, null) == acks.joinToString(",")

    fun recordAckSent(context: Context, acks: List<String>) {
        prefs(context).edit().putString(LAST_ACK_SENT, acks.joinToString(",")).apply()
    }

    fun recordFailure(context: Context, error: String) {
        prefs(context).edit().putString(LAST_ERROR, error.take(80)).apply()
    }

    fun status(context: Context): String {
        val prefs = prefs(context)
        val lastOk = prefs.getLong(LAST_OK, 0L)
        val error = prefs.getString(LAST_ERROR, null)
        if (error != null) return "前回同期エラー: $error"
        if (lastOk == 0L) return "未同期"
        val note = prefs.getString(LAST_NOTE, null)?.let { "\n$it" }.orEmpty()
        return "同期成功：${java.text.SimpleDateFormat("MM/dd HH:mm", java.util.Locale.JAPAN).format(java.util.Date(lastOk))}／予約 ${prefs.getInt(LAST_COUNT, 0)} 件$note"
    }
}
