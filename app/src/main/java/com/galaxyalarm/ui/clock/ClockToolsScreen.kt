package com.galaxyalarm.ui.clock

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galaxyalarm.R
import com.galaxyalarm.timer.StopwatchController
import com.galaxyalarm.timer.TimerController
import com.galaxyalarm.timer.TimerEntry
import com.galaxyalarm.timer.TimerHistoryEntry
import com.galaxyalarm.ui.AlarmRow
import com.galaxyalarm.ui.MainViewModel
import com.galaxyalarm.ui.TimeFormat
import com.galaxyalarm.ui.components.PillLevel
import com.galaxyalarm.ui.components.SectionCard
import com.galaxyalarm.ui.components.StatusPill
import com.galaxyalarm.ui.components.WheelPicker
import com.galaxyalarm.ui.components.pickerBand
import com.galaxyalarm.ui.rememberCurrentTimeMillis
import com.galaxyalarm.ui.theme.Accent
import com.galaxyalarm.ui.theme.AmColor
import com.galaxyalarm.ui.theme.Next
import com.galaxyalarm.ui.theme.Off
import com.galaxyalarm.ui.theme.Ok
import com.galaxyalarm.ui.theme.OnSurfaceDim
import com.galaxyalarm.ui.theme.Surface2
import com.galaxyalarm.ui.theme.ToolHeading
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.delay

/** タイマー専用タブ。 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TimerScreen() {
    val context = LocalContext.current
    val timers by TimerController.timers.collectAsStateWithLifecycle()
    val history by TimerController.history.collectAsStateWithLifecycle()
    var showForm by rememberSaveable { mutableStateOf(true) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 16.dp)
    ) {
        item {
            ToolHeading("タイマー", R.drawable.lumen_timer)
        }
        items(timers, key = { it.id }) { entry ->
            ActiveTimerCard(entry = entry, onCancel = { TimerController.cancel(context, entry.id) })
        }
        if (timers.isEmpty() || showForm) {
            item(key = "add_form") {
                AddTimerForm(history = history) { seconds, soundOn ->
                    TimerController.start(context, seconds, soundOn)
                    showForm = false
                }
            }
        } else {
            item(key = "add_button") {
                OutlinedButton(onClick = { showForm = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("+ タイマーを追加")
                }
            }
        }
    }
}

/** ストップウォッチ専用タブ。 */
@Composable
fun StopwatchScreen() {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 16.dp)
    ) {
        item {
            ToolHeading("ストップウォッチ", R.drawable.lumen_stopwatch)
        }
        item { StopwatchBlock() }
    }
}

/** 現在時刻(日付+大きな時計)だけのカード。 */
@Composable
fun NowCard() {
    val now = rememberCurrentTimeMillis()
    val localTime = formatLocalTime(now)
    val timeText = buildAnnotatedString {
        append(localTime)
        val suffix = localTime.lastIndexOf(' ')
        val seconds = localTime.lastIndexOf(':')
        if (seconds in 1 until suffix) {
            addStyle(SpanStyle(fontSize = 33.sp, color = AmColor), seconds, suffix)
            addStyle(SpanStyle(fontSize = 17.sp, color = AmColor), suffix, length)
        }
    }
    SectionCard(Modifier.fillMaxWidth(), backdrop = R.drawable.lumen_horizon) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text(formatLocalDate(now), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(timeText, style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold)
            }
            LiveDial(now, Modifier.weight(1f).height(78.dp))
        }
    }
}

/** 次のアラームだけのカード(現在時刻とは別に表示)。タップで該当アラーム編集。 */
@Composable
fun NextAlarmCard(nextAlarm: AlarmRow?, onAddAlarm: () -> Unit, onEditAlarm: (Long) -> Unit) {
    val now = rememberCurrentTimeMillis()
    val onClick = nextAlarm?.let { row -> { onEditAlarm(row.alarm.id) } }
    val highlight = if (nextAlarm == null) Off else Next
    SectionCard(Modifier.fillMaxWidth(), onClick = onClick, tint = highlight, luminous = nextAlarm != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("次のアラーム", style = MaterialTheme.typography.titleMedium, color = OnSurfaceDim)
                if (nextAlarm == null) {
                    Text("予定なし", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text("追加するとここに次回時刻が出ます", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    val row = nextAlarm
                    Text(TimeFormat.clock(row.nextTriggerAt!!), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Next)
                    Text(
                        TimeFormat.remaining(row.nextTriggerAt, now) + " / " + TimeFormat.nextTrigger(row.nextTriggerAt, now),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "所属: ${row.groupName}" + row.alarm.label.takeIf { it.isNotBlank() }?.let { " / $it" }.orEmpty(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text("タップしてこのアラームを編集", color = OnSurfaceDim, fontSize = 13.sp)
                }
            }
            if (nextAlarm == null) {
                TextButton(onClick = onAddAlarm) { Text("+ 追加") }
            } else {
                TextButton(onClick = { onEditAlarm(nextAlarm.alarm.id) }) { Text("編集", color = Accent, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
internal fun UpcomingAlarmTile(row: AlarmRow, onEditAlarm: (Long) -> Unit) {
    val alarm = row.alarm
    SectionCard(Modifier.width(132.dp), onClick = { onEditAlarm(alarm.id) }, contentPadding = 8.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                TimeFormat.nextTrigger(row.nextTriggerAt),
                color = Next,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                alarm.label.trim().ifEmpty { row.groupName },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** アラームタブ上部に出す「現在時刻+次のアラーム」カード。 */
@Composable
fun NowAndNextAlarmCard(vm: MainViewModel, onAddAlarm: () -> Unit) {
    val nextAlarm by vm.nextAlarmRow.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    SectionCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(formatLocalDate(now), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(formatLocalTime(now), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                if (nextAlarm == null) {
                    Text("次のアラーム: 予定なし", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    val row = nextAlarm!!
                    Text(
                        "次のアラーム: ${TimeFormat.nextTrigger(row.nextTriggerAt)} ・ ${row.alarm.label.ifBlank { row.groupName }}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            TextButton(onClick = onAddAlarm) { Text("+ 追加") }
        }
    }
}

/** 世界時計カード。 */
@Composable
fun WorldClockCard() {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    WorldClockBlock(now)
}

@Composable
private fun WorldClockBlock(now: Long) {
    val zones = remember {
        listOf(
            "東京" to "Asia/Tokyo",
            "ニューヨーク" to "America/New_York",
            "ロンドン" to "Europe/London",
            "ロサンゼルス" to "America/Los_Angeles"
        )
    }
    SectionCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("世界時計", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            zones.forEach { (city, zoneId) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(city, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatTimeInZone(now, zoneId), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun StopwatchBlock() {
    // 状態はシングルトンに保持(タブ移動で消えない)。
    val running by StopwatchController.running.collectAsStateWithLifecycle()
    val laps by StopwatchController.laps.collectAsStateWithLifecycle()
    var display by remember { mutableLongStateOf(StopwatchController.elapsed()) }

    LaunchedEffect(running) {
        do {
            display = StopwatchController.elapsed()
            delay(50)
        } while (running)
        display = StopwatchController.elapsed()
    }

    SectionCard(Modifier.fillMaxWidth(), tint = if (running) Ok else Off, luminous = running) {
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("ストップウォッチ", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                StatusPill(if (running) "計測中" else "停止", if (running) PillLevel.OK else PillLevel.OFF)
            }
            Spacer(Modifier.height(8.dp))
            Text(formatDuration(display), style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { StopwatchController.lapOrReset() },
                    modifier = Modifier.weight(1f)
                ) { Text(if (running) "ラップ" else "リセット") }
                Button(
                    onClick = { StopwatchController.startStop() },
                    modifier = Modifier.weight(1f)
                ) { Text(if (running) "停止" else "開始") }
            }
            laps.take(5).forEachIndexed { index, lap ->
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("ラップ ${laps.size - index}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatDuration(lap), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ActiveTimerCard(entry: TimerEntry, onCancel: () -> Unit) {
    var nowTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(entry.endAt) {
        while (System.currentTimeMillis() < entry.endAt) {
            nowTick = System.currentTimeMillis()
            delay(250)
        }
        nowTick = System.currentTimeMillis()
    }
    val remaining = ((entry.endAt - nowTick) / 1000L).toInt().coerceAtLeast(0)
    SectionCard(Modifier.fillMaxWidth(), tint = Ok, luminous = true) {
        Column {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("カウントダウン", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                StatusPill("実行中", PillLevel.OK)
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(formatSeconds(remaining), style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold)
                StatusPill(if (entry.soundOn) "音あり" else "音なし", if (entry.soundOn) PillLevel.AUDIO else PillLevel.OFF)
            }
            Text(
                "終了: ${TimeFormat.nextTrigger(entry.endAt, nowTick)}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            Button(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("キャンセル") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddTimerForm(history: List<TimerHistoryEntry>, onStart: (Int, Boolean) -> Unit) {
    var hours by rememberSaveable { mutableIntStateOf(0) }
    var minutes by rememberSaveable { mutableIntStateOf(5) }
    var seconds by rememberSaveable { mutableIntStateOf(0) }
    var resetKey by rememberSaveable { mutableIntStateOf(0) }
    var soundOn by rememberSaveable { mutableStateOf(true) }
    val configuredSeconds = hours * 3600 + minutes * 60 + seconds
    SectionCard(Modifier.fillMaxWidth()) {
        Column {
            Text("新しいタイマー", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            key(resetKey) {
                Row(
                    Modifier.fillMaxWidth().pickerBand(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TimerWheel("時", 24, hours) { hours = it }
                    TimerWheel("分", 60, minutes) { minutes = it }
                    TimerWheel("秒", 60, seconds) { seconds = it }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 3, 5, 10).forEach { m ->
                    OutlinedButton(
                        onClick = { hours = 0; minutes = m; seconds = 0; resetKey++ },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = Surface2),
                        border = null,
                    ) { Text("${m}分") }
                }
            }
            if (history.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text("履歴", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    history.forEach { entry ->
                        OutlinedButton(onClick = {
                            hours = entry.seconds / 3600
                            minutes = (entry.seconds / 60) % 60
                            seconds = entry.seconds % 60
                            soundOn = entry.soundOn
                            resetKey++
                        }) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(formatSeconds(entry.seconds))
                                Text(
                                    if (entry.soundOn) "音あり" else "音なし",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("終了時の鳴り方", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = soundOn, onClick = { soundOn = true }, label = { Text("音あり") })
                FilterChip(selected = !soundOn, onClick = { soundOn = false }, label = { Text("音なし(バイブ)") })
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { onStart(configuredSeconds, soundOn) },
                enabled = configuredSeconds > 0,
                modifier = Modifier.fillMaxWidth()
            ) { Text("開始") }
        }
    }
}

/** アラームタブ(ホーム)に出す「実行中タイマー」カード。実行中のみ表示。 */
@Composable
fun RunningTimerCard() {
    val context = LocalContext.current
    val timers by TimerController.timers.collectAsStateWithLifecycle()
    var nowTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(timers) {
        while (timers.any { it.endAt > System.currentTimeMillis() }) {
            nowTick = System.currentTimeMillis()
            delay(250)
        }
        nowTick = System.currentTimeMillis()
    }
    val activeTimers = timers.filter { it.endAt > nowTick }
    if (activeTimers.isEmpty()) return
    val nearest = activeTimers.minBy { it.endAt }
    val remaining = ((nearest.endAt - nowTick) / 1000L).toInt().coerceAtLeast(0)
    SectionCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (activeTimers.size == 1) "タイマー実行中" else "タイマー ${activeTimers.size}件実行中",
                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(formatSeconds(remaining), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    "終了: ${TimeFormat.nextTrigger(nearest.endAt, nowTick)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(onClick = { TimerController.cancel(context, nearest.id) }) { Text("キャンセル") }
        }
    }
}

@Composable
private fun TimerWheel(label: String, count: Int, value: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        WheelPicker(
            items = (0 until count).map { it.toString().padStart(2, '0') },
            initialIndex = value.coerceIn(0, count - 1),
            modifier = Modifier.width(54.dp),
            loop = true,
            visibleCount = 3,
            showBand = false,
            onSelectedIndex = onChange
        )
        Text(label, modifier = Modifier.padding(start = 2.dp, end = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun formatLocalTime(millis: Long): String =
    SimpleDateFormat("h:mm:ss a", Locale.JAPAN).format(millis)

private fun formatLocalDate(millis: Long): String =
    SimpleDateFormat("yyyy年M月d日 EEEE", Locale.JAPAN).format(millis)

private fun formatTimeInZone(millis: Long, zoneId: String): String =
    SimpleDateFormat("h:mm a", Locale.JAPAN).apply {
        timeZone = TimeZone.getTimeZone(zoneId)
    }.format(millis)

private fun formatDuration(ms: Long): String {
    val total = ms / 10
    val centis = total % 100
    val seconds = (total / 100) % 60
    val minutes = (total / 6000) % 60
    val hours = total / 360000
    return if (hours > 0) {
        String.format(Locale.JAPAN, "%d:%02d:%02d.%02d", hours, minutes, seconds, centis)
    } else {
        String.format(Locale.JAPAN, "%02d:%02d.%02d", minutes, seconds, centis)
    }
}

private fun formatSeconds(seconds: Int): String {
    val h = seconds / 3600
    val m = (seconds / 60) % 60
    val s = seconds % 60
    return if (h > 0) {
        String.format(Locale.JAPAN, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.JAPAN, "%02d:%02d", m, s)
    }
}
