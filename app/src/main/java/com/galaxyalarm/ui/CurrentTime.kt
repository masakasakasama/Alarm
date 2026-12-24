package com.galaxyalarm.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow

// Read wall time on every tick and immediately when lifecycle collection restarts.
internal fun currentTimeFlow(clock: () -> Long = System::currentTimeMillis) = flow {
    while (true) {
        val now = clock()
        emit(now)
        // Align to the next wall-clock boundary, not to when collection happened.
        delay(1000L - Math.floorMod(now, 1000L))
    }
}

@Composable
internal fun rememberCurrentTimeState(): State<Long> {
    val ticks = remember { currentTimeFlow() }
    return ticks.collectAsStateWithLifecycle(initialValue = System.currentTimeMillis())
}

@Composable
internal fun rememberCurrentTimeMillis(): Long = rememberCurrentTimeState().value

private val HomeClockDigits = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
private val HomeClockDate = DateTimeFormatter.ofPattern("uuuu年M月d日 EEEE", Locale.JAPAN)

internal fun homeClockText(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    HomeClockDigits.format(Instant.ofEpochMilli(millis).atZone(zone))

private val GermanyZone = ZoneId.of("Europe/Berlin") // 夏時間は自動で切り替わる
private val GermanyClock = DateTimeFormatter.ofPattern("M/d(E) HH:mm", Locale.JAPAN)

internal fun germanyClockText(millis: Long): String =
    "ドイツ " + GermanyClock.format(Instant.ofEpochMilli(millis).atZone(GermanyZone))

internal fun homeClockDate(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    HomeClockDate.format(Instant.ofEpochMilli(millis).atZone(zone))
