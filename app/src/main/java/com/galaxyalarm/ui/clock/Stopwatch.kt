package com.galaxyalarm.ui.clock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galaxyalarm.R
import com.galaxyalarm.timer.StopwatchController
import com.galaxyalarm.ui.components.PillLevel
import com.galaxyalarm.ui.components.StatusPill
import com.galaxyalarm.ui.theme.Accent
import com.galaxyalarm.ui.theme.Chronograph
import com.galaxyalarm.ui.theme.Instrument
import com.galaxyalarm.ui.theme.InstrumentButton
import com.galaxyalarm.ui.theme.Ok
import com.galaxyalarm.ui.theme.OnSurfaceDim
import com.galaxyalarm.ui.theme.Surface1
import java.util.Locale
import kotlinx.coroutines.delay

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
