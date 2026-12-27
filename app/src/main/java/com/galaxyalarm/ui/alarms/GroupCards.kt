package com.galaxyalarm.ui.alarms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.galaxyalarm.ui.GroupRow
import com.galaxyalarm.ui.TimeFormat
import com.galaxyalarm.ui.theme.OnSurfaceDim
import com.galaxyalarm.ui.theme.ReservationState
import com.galaxyalarm.ui.theme.reservationState
import com.galaxyalarm.ui.theme.alarmSwitchColors
import com.galaxyalarm.ui.theme.enamel

@Composable
internal fun GroupStrip(
    rows: List<GroupRow>,
    onOpenGroup: (Long) -> Unit,
    onToggle: (com.galaxyalarm.data.entity.AlarmGroup, Boolean) -> Unit,
) {
    val sections = remember(rows) { homeGroupColumns(rows) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val room = maxWidth.value / LocalDensity.current.fontScale
        val columns = when {
            room < 215 -> 1
            room < 318 -> 2
            else -> 3
        }
        val primaryColumns = remember { HomeGroupColumn.entries.filterNot { it == HomeGroupColumn.OTHER } }

        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(
                "グループ",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )

            if (columns == 3 && primaryColumns.any { it in sections }) {
                // These are columns, not rows: fix the left-to-right category order and
                // stack every card in its own category, regardless of incoming list order.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    primaryColumns.forEach { category ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            sections[category]?.let { groups ->
                                HomeGroupHeading(category)
                                groups.forEach { row ->
                                    CompactGroupCard(row, onOpenGroup, onToggle, Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }

            // Large text gets wider cards. Keep other groups separate from the three dedicated columns.
            sections.forEach { (category, groups) ->
                if (columns < 3 || category == HomeGroupColumn.OTHER) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        HomeGroupHeading(category)
                        groups.chunked(columns).forEach { groupRow ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                groupRow.forEach { row ->
                                    CompactGroupCard(row, onOpenGroup, onToggle, Modifier.weight(1f))
                                }
                                repeat(columns - groupRow.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeGroupHeading(category: HomeGroupColumn) {
    Text(
        category.title,
        color = OnSurfaceDim,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.semantics { heading() }.padding(start = 3.dp),
    )
}

@Composable
private fun CompactGroupCard(
    row: GroupRow,
    onOpenGroup: (Long) -> Unit,
    onToggle: (com.galaxyalarm.data.entity.AlarmGroup, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = reservationState(row.isOn, row.nextTriggerAt)
    Card(
        onClick = { onOpenGroup(row.group.id) },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier,
    ) {
        Column(
            Modifier.enamel(14.dp, Color.White).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    row.group.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.requiredSize(30.dp).wrapContentSize(Alignment.Center)) {
                    Switch(
                        checked = row.isOn,
                        colors = alarmSwitchColors(),
                        onCheckedChange = { onToggle(row.group, it) },
                        modifier = Modifier.scale(0.5f).semantics {
                            contentDescription = "${row.group.name}の切替"
                        },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "${row.enabledCount}/${row.totalCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    if (status == ReservationState.NEXT) TimeFormat.nextTrigger(row.nextTriggerAt) else status.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = status.color,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
