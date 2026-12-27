package com.galaxyalarm.ui.clock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.galaxyalarm.ui.components.SectionCard
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.delay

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

private fun formatTimeInZone(millis: Long, zoneId: String): String =
    SimpleDateFormat("h:mm a", Locale.JAPAN).apply {
        timeZone = TimeZone.getTimeZone(zoneId)
    }.format(millis)
