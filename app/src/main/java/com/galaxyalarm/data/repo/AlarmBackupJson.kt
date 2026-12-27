package com.galaxyalarm.data.repo

import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.model.SoundMode
import com.galaxyalarm.data.model.VibrationPattern
import org.json.JSONArray
import org.json.JSONObject

/** バックアップのJSON形式。項目名は過去のバックアップとの互換のため変えない。 */
internal object AlarmBackupJson {
    private const val SCHEMA_VERSION = 1

    fun encode(groups: List<AlarmGroup>, alarms: List<AlarmItem>): String {
        val groupNames = groups.associate { it.id to it.name }
        return JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put("groups", JSONArray().apply {
                groups.filterNot { AlarmRepository.isDefaultGroupName(it.name) }.forEach { put(encodeGroup(it)) }
            })
            .put("alarms", JSONArray().apply {
                alarms.forEach { put(encodeAlarm(it, groupNames[it.groupId] ?: AlarmRepository.DEFAULT_GROUP_NAME)) }
            })
            .toString()
    }

    private fun encodeGroup(group: AlarmGroup): JSONObject = JSONObject()
        .put("localId", group.id)
        .put("name", group.name)
        .put("enabled", group.enabled)
        .put("sortOrder", group.sortOrder)

    private fun encodeAlarm(alarm: AlarmItem, groupName: String): JSONObject = JSONObject()
        .put("groupLocalId", alarm.groupId)
        .put("groupName", groupName)
        .put("label", alarm.label)
        .put("hour", alarm.hour)
        .put("minute", alarm.minute)
        .put("weekdaysMask", alarm.weekdaysMask)
        .put("enabled", alarm.enabled)
        .put("soundMode", alarm.soundMode.name)
        .put("ringtoneUri", alarm.ringtoneUri)
        .put("vibrationEnabled", alarm.vibrationEnabled)
        .put("vibrationPattern", alarm.vibrationPattern.name)
        .put("snoozeEnabled", alarm.snoozeEnabled)
        .put("snoozeMinutes", alarm.snoozeMinutes)
        .put("maxSnoozeCount", alarm.maxSnoozeCount)
        .put("autoStopMinutes", alarm.autoStopMinutes)
        .put("fadeInSeconds", alarm.fadeInSeconds)

    /** 1件のアラーム。enabled はバックアップ上の希望値。未対応の値は例外にする。 */
    fun decodeAlarm(json: JSONObject, groupId: Long): AlarmItem = AlarmItem(
        groupId = groupId,
        label = json.optString("label"),
        hour = json.optInt("hour"),
        minute = json.optInt("minute"),
        weekdaysMask = json.optInt("weekdaysMask"),
        enabled = json.optBoolean("enabled", true),
        soundMode = enumValue(json.optString("soundMode"), SoundMode.SOUND),
        ringtoneUri = if (json.isNull("ringtoneUri")) null
            else json.optString("ringtoneUri").takeIf(String::isNotBlank),
        vibrationEnabled = json.optBoolean("vibrationEnabled", true),
        vibrationPattern = enumValue(json.optString("vibrationPattern"), VibrationPattern.SHORT),
        snoozeEnabled = json.optBoolean("snoozeEnabled", true),
        snoozeMinutes = json.optInt("snoozeMinutes", 5),
        maxSnoozeCount = json.optInt("maxSnoozeCount", 3),
        autoStopMinutes = json.optInt("autoStopMinutes", 5),
        fadeInSeconds = json.optInt("fadeInSeconds", 0),
    ).withSafeSoundMode()

    private inline fun <reified T : Enum<T>> enumValue(name: String, default: T): T =
        if (name.isBlank()) default else runCatching { enumValueOf<T>(name) }
            .getOrElse { throw IllegalArgumentException("バックアップに未対応の設定があります: $name") }
}
