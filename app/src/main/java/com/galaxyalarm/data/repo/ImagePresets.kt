package com.galaxyalarm.data.repo

import com.galaxyalarm.data.model.SoundMode

internal data class PresetGroup(val name: String, val alarms: List<PresetAlarm>)

internal data class PresetAlarm(
    val hour: Int,
    val minute: Int,
    val label: String = "",
    val soundMode: SoundMode = SoundMode.SOUND,
)

/** 画像から起こした初期グループ。すべてOFFで追加する。 */
internal val IMAGE_PRESET_GROUPS = listOf(
    PresetGroup("電車内", listOf(
        PresetAlarm(0, 45),
        PresetAlarm(7, 48),
        PresetAlarm(8, 30, "ロマンスカー"),
        PresetAlarm(9, 30),
        PresetAlarm(12, 0),
        PresetAlarm(12, 59),
        PresetAlarm(13, 0),
    )),
    PresetGroup("ロマ 8:31発", listOf(
        PresetAlarm(7, 15),
        PresetAlarm(7, 20),
        PresetAlarm(7, 25),
        PresetAlarm(7, 40),
        PresetAlarm(8, 28),
        PresetAlarm(9, 23, "音なし", SoundMode.VIBRATE_ONLY),
    )),
    PresetGroup("ホテル", listOf(
        PresetAlarm(8, 46),
        PresetAlarm(8, 50),
        PresetAlarm(8, 55),
        PresetAlarm(9, 0),
        PresetAlarm(9, 15),
    )),
    PresetGroup("在宅", listOf(
        PresetAlarm(8, 35),
        PresetAlarm(8, 40),
        PresetAlarm(8, 45),
        PresetAlarm(12, 58),
    )),
    PresetGroup("午前在宅", listOf(
        PresetAlarm(8, 15),
        PresetAlarm(8, 20),
        PresetAlarm(8, 25),
        PresetAlarm(8, 30),
    )),
    // 飛行機(フライト用)。時刻は未定のため空グループとして用意。
    PresetGroup("飛行機", emptyList()),
)
