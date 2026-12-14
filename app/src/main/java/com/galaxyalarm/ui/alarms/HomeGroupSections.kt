package com.galaxyalarm.ui.alarms

import com.galaxyalarm.data.model.isSilentGroup
import com.galaxyalarm.ui.GroupRow

internal enum class HomeGroupCategory(val title: String, val primaryColumn: Boolean = false) {
    WAKE_AND_SILENT("音無し・起床", primaryColumn = true),
    ROMANCECAR("ロマ", primaryColumn = true),
    AT_HOME("在宅", primaryColumn = true),
    HOTEL("ホテル"),
    OTHER("その他"),
}

/** Presentation only. Keep the repository's order inside each category. */
internal fun homeGroupSections(rows: List<GroupRow>): List<Pair<HomeGroupCategory, List<GroupRow>>> {
    val groupsByCategory = rows.groupBy { row ->
        val name = row.group.name.trim()
        when {
            isSilentGroup(name) || name.startsWith("起床") -> HomeGroupCategory.WAKE_AND_SILENT
            name.startsWith("ロマ") -> HomeGroupCategory.ROMANCECAR
            name.startsWith("ホテル") -> HomeGroupCategory.HOTEL
            name.contains("在宅") -> HomeGroupCategory.AT_HOME
            else -> HomeGroupCategory.OTHER
        }
    }
    return HomeGroupCategory.entries.mapNotNull { category ->
        groupsByCategory[category]?.let { category to it }
    }
}
