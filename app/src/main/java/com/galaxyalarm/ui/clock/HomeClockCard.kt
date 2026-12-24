package com.galaxyalarm.ui.clock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.galaxyalarm.R
import com.galaxyalarm.ui.AlarmRow
import com.galaxyalarm.ui.TimeFormat
import com.galaxyalarm.ui.components.SectionCard
import com.galaxyalarm.ui.germanyClockText
import com.galaxyalarm.ui.homeClockDate
import com.galaxyalarm.ui.homeClockText
import com.galaxyalarm.ui.theme.AmColor
import com.galaxyalarm.ui.theme.Next
import com.galaxyalarm.ui.theme.OnSurfaceDim

@Composable
internal fun HomeClockCard(clock: State<Long>) {
    SectionCard(Modifier.fillMaxWidth(), backdrop = R.drawable.lumen_horizon) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fontScale = LocalDensity.current.fontScale
            val showDial = maxWidth.value / fontScale >= 316f
            val dialWidth = if (showDial) 88.dp else 0.dp
            // Nunito's 0–9 have equal advances. Leave room for both separators
            // without shrinking only some digits or clipping under larger font scales.
            val available = (maxWidth - dialWidth - if (showDial) 8.dp else 0.dp).value
            val size = (available / fontScale * .225f).coerceIn(20f, 74f).sp
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    GermanyTime(clock)
                    Text(
                        "現在時刻",
                        color = AmColor,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                    DigitalReadout(clock, size)
                    ClockDate(clock)
                }
                if (showDial) CurrentTimeDial(clock, Modifier.width(dialWidth).height(98.dp))
            }
        }
    }
}

@Composable
private fun DigitalReadout(clock: State<Long>, size: TextUnit) {
    // Intentionally not an accessibility live region: it reads when selected,
    // without asking a screen reader to announce each new second.
    Text(
        homeClockText(clock.value),
        style = MaterialTheme.typography.displayLarge,
        fontSize = size,
        fontWeight = FontWeight.ExtraBold,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun ClockDate(clock: State<Long>) {
    val date by remember(clock) { derivedStateOf(structuralEqualityPolicy()) { homeClockDate(clock.value) } }
    Text(date, style = MaterialTheme.typography.bodyMedium, color = AmColor)
}

@Composable
private fun GermanyTime(clock: State<Long>) {
    val text by remember(clock) { derivedStateOf(structuralEqualityPolicy()) { germanyClockText(clock.value) } }
    Text(text, style = MaterialTheme.typography.labelSmall, color = OnSurfaceDim, maxLines = 1, softWrap = false)
}

@Composable
private fun CurrentTimeDial(clock: State<Long>, modifier: Modifier) {
    LiveDial(clock.value, modifier)
}

private data class NextReadout(val clock: String, val day: String, val remaining: String)

@Composable
internal fun NextAlarmCard(
    nextAlarm: AlarmRow?,
    clock: State<Long>,
    onAddAlarm: () -> Unit,
    onEditAlarm: (Long) -> Unit,
) {
    val trigger = nextAlarm?.nextTriggerAt
    val display by remember(clock, trigger) {
        derivedStateOf(structuralEqualityPolicy()) {
            if (trigger == null) null else {
                val now = clock.value
                NextReadout(TimeFormat.clock(trigger), TimeFormat.nextTriggerDay(trigger, now), TimeFormat.remaining(trigger, now))
            }
        }
    }
    val onClick = nextAlarm?.let { row -> { onEditAlarm(row.alarm.id) } }
    SectionCard(
        Modifier.fillMaxWidth(),
        onClick = onClick,
        contentPadding = 12.dp,
        tint = Color.White,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "次のアラーム",
                    color = Next,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.semantics { heading() },
                )
                val next = display
                if (next == null) {
                    Text("予定なし", style = MaterialTheme.typography.titleLarge)
                } else {
                    Text(
                        "${next.day} ${next.clock}",
                        color = Next,
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    val name = listOf(nextAlarm?.groupName.orEmpty(), nextAlarm?.alarm?.label.orEmpty())
                        .filter { it.isNotBlank() }.joinToString(" / ")
                    Text(
                        if (name.isBlank()) next.remaining else "${next.remaining} · $name",
                        color = OnSurfaceDim,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (nextAlarm == null) {
                TextButton(onClick = onAddAlarm) { Text("+ 追加") }
            } else {
                TextButton(onClick = { onEditAlarm(nextAlarm.alarm.id) }) { Text("編集", fontWeight = FontWeight.Bold) }
            }
        }
    }
}
