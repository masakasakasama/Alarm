package com.galaxyalarm.ui.alarms

import com.galaxyalarm.data.model.isSilentGroup
import com.galaxyalarm.ui.GroupRow

internal enum class HomeGroupColumn(val title: String) {
    SILENT_WAKE_HOME("音無し・在宅"),
    ROMANCECAR("ロマンスカー"),
    HOTEL("ホテル"),
    OTHER("その他"),
}

private enum class HomeGroupKind(val column: HomeGroupColumn) {
    WAKE_AND_SILENT(HomeGroupColumn.SILENT_WAKE_HOME),
    AT_HOME(HomeGroupColumn.SILENT_WAKE_HOME),
    ROMANCECAR(HomeGroupColumn.ROMANCECAR),
    HOTEL(HomeGroupColumn.HOTEL),
    OTHER(HomeGroupColumn.OTHER),
}

/** Presentation only. Keep the repository's order within each group kind. */
internal fun homeGroupColumns(rows: List<GroupRow>): Map<HomeGroupColumn, List<GroupRow>> {
    val groupsByKind = rows.groupBy { row ->
        val name = row.group.name.trim()
        when {
            isSilentGroup(name) || name.startsWith("起床") -> HomeGroupKind.WAKE_AND_SILENT
            name.startsWith("ロマ") -> HomeGroupKind.ROMANCECAR
            name.startsWith("ホテル") -> HomeGroupKind.HOTEL
            name.contains("在宅") -> HomeGroupKind.AT_HOME
            else -> HomeGroupKind.OTHER
        }
    }
    return HomeGroupColumn.entries.mapNotNull { column ->
        val groups = HomeGroupKind.entries
            .filter { it.column == column }
            .flatMap { groupsByKind[it].orEmpty() }
        if (groups.isEmpty()) null else column to groups
    }.toMap()
}
