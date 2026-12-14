package com.galaxyalarm.ui.clock

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import com.galaxyalarm.ui.theme.AccentDim
import com.galaxyalarm.ui.theme.AmColor
import com.galaxyalarm.ui.theme.Bg
import com.galaxyalarm.ui.theme.Chronograph
import com.galaxyalarm.ui.theme.Danger
import com.galaxyalarm.ui.theme.Instrument
import com.galaxyalarm.ui.theme.InstrumentButton
import com.galaxyalarm.ui.theme.Next
import com.galaxyalarm.ui.theme.Ok
import com.galaxyalarm.ui.theme.OnSurfaceDim
import com.galaxyalarm.ui.theme.Surface1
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
            Text("タイマー", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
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
            Text("ストップウォッチ", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        }
        item { StopwatchBlock() }
    }
}

/** The analog clock is local time; only the verified reservation drives the large readout. */
@Composable
fun NextAlarmCard(nextAlarm: AlarmRow?, onAddAlarm: () -> Unit, onEditAlarm: (Long) -> Unit) {
    val now = rememberCurrentTimeMillis()
    val onClick = nextAlarm?.let { row -> { onEditAlarm(row.alarm.id) } }
    val trigger = nextAlarm?.nextTriggerAt
    val room = (LocalConfiguration.current.screenWidthDp - 70) / LocalDensity.current.fontScale
    val narrow = room < 278
    SectionCard(
        Modifier.fillMaxWidth(),
        onClick = onClick,
        contentPadding = 0.dp,
        backdrop = R.drawable.lumen_horizon,
    ) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 18.dp, top = 18.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("次のアラーム", color = Next, style = MaterialTheme.typography.titleMedium)
                    if (trigger != null) {
                        val clock = TimeFormat.clock(trigger)
                        val digits = buildAnnotatedString {
                            append(clock)
                            val suffix = clock.indexOf(' ')
                            if (suffix > 0) addStyle(SpanStyle(fontSize = 20.sp, color = AmColor), suffix, length)
                        }
                        Text(digits, fontSize = (room * .18f).coerceIn(34f, 58f).sp, fontWeight = FontWeight.ExtraBold,
                            style = MaterialTheme.typography.displayLarge, letterSpacing = (-1).sp)
                        val day = TimeFormat.nextTriggerDay(trigger, now)
                        val separator = if (narrow || day.length > 3) "\n" else "  ·  "
                        Text(day + separator + TimeFormat.remaining(trigger, now),
                            color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                        Text(
                            listOf(nextAlarm.groupName, nextAlarm.alarm.label).filter { it.isNotBlank() }.joinToString("  /  "),
                            color = AmColor, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        Text("予定なし", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineLarge)
                        Text("追加するとここに次回時刻が出ます", color = AmColor, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (room > 197) {
                    LiveDial(now, Modifier.weight(if (narrow) .43f else .56f).height(90.dp))
                }
            }
            Row(
                Modifier.fillMaxWidth().background(Bg.copy(alpha = .83f)).padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    formatLocalDate(now) + (if (narrow) "\n" else "   ") + formatLocalTime(now),
                    modifier = Modifier.weight(1f), color = AmColor, style = MaterialTheme.typography.bodyMedium,
                )
                if (nextAlarm == null) {
                    TextButton(onClick = onAddAlarm) { Text("+ 追加") }
                } else {
                    TextButton(onClick = { onEditAlarm(nextAlarm.alarm.id) }) { Text("編集", fontWeight = FontWeight.Bold) }
                }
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

    Column(Modifier.fillMaxWidth()) {
        Chronograph(progress = (display % 60_000L) / 60_000f, accent = if (running) Ok else Accent) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Instrument(R.drawable.lumen_stopwatch, Modifier.size(42.dp), active = running)
                Text(
                    formatDuration(display), style = MaterialTheme.typography.displayLarge,
                    fontSize = if (display >= 3_600_000L) 34.sp else 46.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                StatusPill(if (running) "計測中" else "停止", if (running) PillLevel.OK else PillLevel.OFF)
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { StopwatchController.lapOrReset() },
                modifier = Modifier.weight(1f).heightIn(min = 54.dp),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = Surface1),
                border = null,
            ) { Text(if (running) "ラップ" else "リセット") }
            InstrumentButton(
                if (running) "停止" else "開始",
                onClick = { StopwatchController.startStop() },
                modifier = Modifier.weight(1f),
            )
        }
        laps.take(5).forEachIndexed { index, lap ->
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("ラップ ${laps.size - index}", color = OnSurfaceDim)
                Text(formatDuration(lap), fontWeight = FontWeight.Bold)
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
    val fraction = (entry.endAt - nowTick).toFloat() / (entry.totalSeconds.coerceAtLeast(1) * 1000f)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Chronograph(fraction, accent = Ok) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill("実行中", PillLevel.OK)
                Text(formatSeconds(remaining), style = MaterialTheme.typography.displayLarge,
                    fontSize = if (remaining >= 3600) 44.sp else 61.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    "終了: ${TimeFormat.nextTrigger(entry.endAt, nowTick)}",
                    style = MaterialTheme.typography.bodyMedium, color = OnSurfaceDim,
                )
                StatusPill(if (entry.soundOn) "音あり" else "音なし", if (entry.soundOn) PillLevel.AUDIO else PillLevel.OFF)
            }
        }
        Spacer(Modifier.height(16.dp))
        OutlinedButton(
            onClick = onCancel, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger, containerColor = Danger.copy(alpha = .08f)),
            border = null,
        ) { Text("キャンセル") }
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
    Column(Modifier.fillMaxWidth()) {
        Chronograph(progress = null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Instrument(R.drawable.lumen_timer, Modifier.size(40.dp))
                Text("新しいタイマー", style = MaterialTheme.typography.labelMedium, color = OnSurfaceDim)
                Spacer(Modifier.height(4.dp))
                key(resetKey) {
                    Row(
                        Modifier.fillMaxWidth(.77f).pickerBand(48.dp),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TimerWheel("時", 24, hours) { hours = it }
                        TimerWheel("分", 60, minutes) { minutes = it }
                        TimerWheel("秒", 60, seconds) { seconds = it }
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 3, 5, 10).forEach { m ->
                OutlinedButton(
                    onClick = { hours = 0; minutes = m; seconds = 0; resetKey++ },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (configuredSeconds == m * 60) AccentDim else Surface1,
                        contentColor = if (configuredSeconds == m * 60) Next else OnSurfaceDim,
                    ),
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
        Spacer(Modifier.height(20.dp))
        Text("終了時の鳴り方", style = MaterialTheme.typography.titleMedium, color = OnSurfaceDim)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SoundChoice("音あり", soundOn, Modifier.weight(1f)) { soundOn = true }
            SoundChoice("音なし(バイブ)", !soundOn, Modifier.weight(1f)) { soundOn = false }
        }
        Spacer(Modifier.height(22.dp))
        InstrumentButton(
            "開始", onClick = { onStart(configuredSeconds, soundOn) },
            enabled = configuredSeconds > 0, modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SoundChoice(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
        modifier = modifier.heightIn(min = 46.dp),
        shape = RoundedCornerShape(14.dp),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Surface1, labelColor = OnSurfaceDim,
            selectedContainerColor = Ok.copy(alpha = .15f), selectedLabelColor = Ok,
        ),
        border = null,
    )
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
private fun RowScope.TimerWheel(label: String, count: Int, value: Int, onChange: (Int) -> Unit) {
    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        WheelPicker(
            items = (0 until count).map { it.toString().padStart(2, '0') },
            initialIndex = value.coerceIn(0, count - 1),
            modifier = Modifier.weight(1f),
            loop = true, visibleCount = 3, itemHeight = 48.dp,
            onSelectedIndex = onChange,
        )
        Text(label, color = OnSurfaceDim, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(end = 6.dp))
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
