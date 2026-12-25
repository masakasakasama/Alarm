package com.galaxyalarm.data.repo

import android.content.Context
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/**
 * 利用者が手動でOFF/削除した「この日時の鳴動」の記録。参照するのは自動同期だけ。
 * 鳴る時刻を過ぎた記録は捨てるので、翌日以降の同じ時刻には影響しない。
 */
class ManualOffStore(context: Context) {
    data class Entry(
        val groupId: Long,
        val groupName: String,
        val hour: Int,
        val minute: Int,
        val sound: Boolean,
        val ringAtMs: Long,
    )

    private val prefs = context.createDeviceProtectedStorageContext()
        .getSharedPreferences("manual_alarm_off", Context.MODE_PRIVATE)

    fun add(entry: Entry) = write(entries().filterNot { it == entry } + entry)

    fun removeIf(predicate: (Entry) -> Boolean) = write(entries().filterNot(predicate))

    /** 指定した枠の、この回(1分以内)の鳴動が手動で取り消されているか。 */
    fun contains(
        groupIds: Set<Long>, groupName: String, hour: Int, minute: Int, sound: Boolean, ringAtMs: Long,
    ): Boolean = entries().any {
        (it.groupId in groupIds || it.groupName == groupName) &&
            it.hour == hour && it.minute == minute && it.sound == sound &&
            abs(it.ringAtMs - ringAtMs) < SAME_RING_MS
    }

    fun entries(now: Long = System.currentTimeMillis()): List<Entry> = runCatching {
        val array = JSONArray(prefs.getString(KEY, "[]") ?: "[]")
        (0 until array.length()).map { index ->
            val json = array.getJSONObject(index)
            Entry(
                json.getLong("groupId"), json.getString("groupName"), json.getInt("hour"),
                json.getInt("minute"), json.getBoolean("sound"), json.getLong("ringAtMs"),
            )
        }.filter { it.ringAtMs + SAME_RING_MS > now }
    }.getOrDefault(emptyList())

    private fun write(entries: List<Entry>) {
        val array = JSONArray()
        entries.forEach {
            array.put(
                JSONObject().put("groupId", it.groupId).put("groupName", it.groupName)
                    .put("hour", it.hour).put("minute", it.minute).put("sound", it.sound)
                    .put("ringAtMs", it.ringAtMs),
            )
        }
        // 記録に失敗しても、OFF操作そのものは止めない。
        prefs.edit().putString(KEY, array.toString()).commit()
    }

    private companion object {
        const val KEY = "entries"
        const val SAME_RING_MS = 60_000L
    }
}
