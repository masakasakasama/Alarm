package com.galaxyalarm.automation

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * What a self-addressed "point event" means. Whether it rings is decided here, from its purpose
 * (see integrations/ALARM_POLICY.md), never from the route it arrived on.
 *
 *  - sound  : audible alarm (needed AND allowed: asleep or high loss, at home / in a private room)
 *  - snooze : whether the generated alarm may be snoozed
 *  - maxFutureMs : how far ahead of its ring time the alarm is armed. Alarms store a bare HH:mm, so
 *    this must stay below 24 h or the OS would ring on the wrong day. DEADLINE keeps its original 12 h.
 */
enum class PointKind(
    val token: String,
    val label: String,
    val sound: Boolean,
    val groupName: String,
    val maxFutureMs: Long,
    val snooze: Boolean,
) {
    DEADLINE("deadline", "無料キャンセル期限", false, "音無し", 12L * HOUR_MS, false),
    NOTICE("notice", "通知", false, "音無し", POINT_HORIZON_MS, false),
    WAKE("wake", "起床", true, "起床", POINT_HORIZON_MS, true),
    IMPORTANT("important", "重要", true, "重要", POINT_HORIZON_MS, false);

    companion object {
        /** Station text that older feeds (Apps Script v5/v6) send for every point event. */
        const val LEGACY_STATION = "無料キャンセル期限"

        fun fromToken(token: String?): PointKind? {
            val wanted = token?.trim()?.lowercase(Locale.ROOT) ?: return null
            return values().firstOrNull { it.token == wanted }
        }

        /** Groups that hold audible point alarms. They must never be named like the silent group. */
        val soundGroupNames: Set<String> = values().filter { it.sound }.map { it.groupName }.toSet()
    }
}

/** [fallback] is true when the feed named a kind this app does not know. */
data class PointResolution(val kind: PointKind, val fallback: Boolean)

/**
 * Decide the kind of a feed entry.
 *  - the feed names a kind  -> that kind; an unknown name fails LOUD (audible) so a missed
 *    wake-up is never the result of a typo
 *  - no kind (older feed)   -> only the fixed deadline station marks a point event
 *  - otherwise              -> null: an ordinary train booking
 */
fun resolvePointKind(kindToken: String?, station: String): PointResolution? {
    if (kindToken != null) {
        val known = PointKind.fromToken(kindToken)
        return if (known != null) PointResolution(known, false) else PointResolution(PointKind.IMPORTANT, true)
    }
    return if (station == PointKind.LEGACY_STATION) PointResolution(PointKind.DEADLINE, false) else null
}

/** One line for the sync status screen so the registered result (time, kind, sound) is visible. */
fun describePoint(kind: PointKind, ringAtMs: Long, fallback: Boolean): String {
    val format = SimpleDateFormat("MM/dd HH:mm", Locale.JAPAN).apply { timeZone = TimeZone.getTimeZone("Asia/Tokyo") }
    val sound = if (kind.sound) "音あり" else "振動のみ"
    val name = if (fallback) "未知の種別" else kind.label
    return "${format.format(Date(ringAtMs))} $name（$sound）"
}

/**
 * Kinds a feed deletion ("kind" of an [ALARM-DELETE] mail) applies to. "any", or a word this app does not
 * know, covers every kind: a deletion only ever touches the one instant it names.
 */
fun pointKindsForDeletion(token: String?): Set<PointKind> =
    PointKind.fromToken(token)?.let { setOf(it) } ?: PointKind.values().toSet()

/** Result of an explicit deletion, as reported back to the feed (which mails the confirmation). */
object DeletionResult {
    const val DISABLED = "disabled"   // was armed, now switched off
    const val ABSENT = "absent"       // nothing was armed for that instant
    const val KEPT = "kept"           // the feed still lists a registration for that instant
    const val SHARED = "shared"       // the slot also serves another active event, left on
    const val MANUAL = "manual"       // a named manual alarm at that instant, never touched

    fun label(result: String): String = when (result) {
        DISABLED -> "解除済み"
        ABSENT -> "解除済み（未登録だった）"
        KEPT -> "未解除: 同時刻の登録が有効"
        SHARED -> "未解除: 別アラームと共有"
        MANUAL -> "未解除: 手動アラーム"
        else -> result
    }
}

/** One status line per deletion: "削除 12/14 23:30 無料キャンセル期限 → 解除済み". */
fun describeDeletion(token: String, atMs: Long, result: String): String {
    val format = SimpleDateFormat("MM/dd HH:mm", Locale.JAPAN).apply { timeZone = TimeZone.getTimeZone("Asia/Tokyo") }
    val name = PointKind.fromToken(token)?.label ?: "全種別"
    return "削除 ${format.format(Date(atMs - RomancecarSlotRules.LEAD_MS))} $name → ${DeletionResult.label(result)}"
}

/** Status line for a ring that was not registered because the user turned it off or deleted it. */
fun describeManualSkip(ringAtMs: Long): String {
    val format = SimpleDateFormat("MM/dd HH:mm", Locale.JAPAN).apply { timeZone = TimeZone.getTimeZone("Asia/Tokyo") }
    return "${format.format(Date(ringAtMs))} は手動OFFのため未登録"
}

private const val HOUR_MS = 60L * 60_000L
private const val POINT_HORIZON_MS = 23L * HOUR_MS
