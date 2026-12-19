package com.galaxyalarm.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// AM/PM describes the time, not the reservation or the switch state.
internal enum class AlarmPeriod(val label: String, val foreground: Color, val container: Color) {
    AM("AM", Color(0xFFB2DFFF), Color(0xFF203B50)),
    PM("PM", Color(0xFFF1C4FF), Color(0xFF462D56));

    companion object {
        fun fromHour(hour24: Int) = if (hour24 < 12) AM else PM
    }
}

@Composable
internal fun AlarmPeriodBadge(hour24: Int, modifier: Modifier = Modifier) {
    val period = AlarmPeriod.fromHour(hour24)
    Text(
        text = period.label,
        color = period.foreground,
        style = MaterialTheme.typography.labelSmall,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.35.sp,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .background(period.container, RoundedCornerShape(5.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}
