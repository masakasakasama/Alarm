package com.galaxyalarm.data.repo

import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.model.AlarmDefinitionKey
import com.galaxyalarm.data.model.SoundMode

/** 音なしは必ずバイブを伴う。旧SILENTもここで寄せる。 */
internal fun AlarmItem.withSafeSoundMode(): AlarmItem =
    if (soundMode == SoundMode.SILENT || soundMode == SoundMode.VIBRATE_ONLY) {
        copy(soundMode = SoundMode.VIBRATE_ONLY, vibrationEnabled = true)
    } else {
        this
    }

internal fun AlarmItem.isAudible(): Boolean = withSafeSoundMode().soundMode == SoundMode.SOUND

private const val UNGROUPED_IDENTITY = Long.MIN_VALUE

/** ON/OFF以外が同じなら同じ鍵。「グループなし」の行はまとめて1つのグループとみなす。 */
internal fun AlarmItem.definitionKey(ungroupedIds: Set<Long>): AlarmDefinitionKey =
    AlarmDefinitionKey.from(
        withSafeSoundMode(),
        groupIdentity = if (groupId in ungroupedIds) UNGROUPED_IDENTITY else groupId,
    )

internal fun findDuplicate(
    existing: List<AlarmItem>,
    candidate: AlarmItem,
    ungroupedIds: Set<Long>,
    excludingId: Long,
): AlarmItem? {
    val key = candidate.definitionKey(ungroupedIds)
    return existing.firstOrNull { it.id != excludingId && it.definitionKey(ungroupedIds) == key }
}
