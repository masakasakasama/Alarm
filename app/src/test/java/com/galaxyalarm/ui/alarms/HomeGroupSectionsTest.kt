package com.galaxyalarm.ui.alarms

import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.ui.GroupRow
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeGroupSectionsTest {
    private fun row(id: Long, name: String, active: Boolean = false) = GroupRow(
        group = AlarmGroup(id = id, name = name),
        enabledCount = if (active) 1 else 0,
        totalCount = 1,
        nextTriggerAt = if (active) 1797256272000L else null,
    )

    @Test
    fun mixedGroupsAppearExactlyOnceInCategoryOrderAndKeepOriginalState() {
        val silent = row(1, "音無し")
        val earlyTrain = row(2, "ロマ 8:11発")
        val firstHotel = row(3, "ホテル 9:05")
        val secondTrain = row(4, "ロマ 8:31発")
        val otherHotel = row(5, "ホテル 9:20")
        val home = row(6, "在宅")
        val thirdTrain = row(7, "ロマ 7:37発")
        val morningHome = row(8, "午前在宅", active = true)
        val wake = row(9, "起床")
        val other = row(10, "休日")
        val input = listOf(silent, earlyTrain, firstHotel, secondTrain, otherHotel, home, thirdTrain, morningHome, wake, other)

        assertEquals(
            listOf(
                HomeGroupCategory.WAKE_AND_SILENT to listOf(silent, wake),
                HomeGroupCategory.ROMANCECAR to listOf(earlyTrain, secondTrain, thirdTrain),
                HomeGroupCategory.AT_HOME to listOf(home, morningHome),
                HomeGroupCategory.HOTEL to listOf(firstHotel, otherHotel),
                HomeGroupCategory.OTHER to listOf(other),
            ),
            homeGroupSections(input),
        )
    }

    @Test
    fun omitsEmptyHeadingsAndRecognizesExistingSilentAliases() {
        val variants = listOf(row(1, " 音なし "), row(2, "音無"), row(3, "起床"))
        assertEquals(listOf(HomeGroupCategory.WAKE_AND_SILENT to variants), homeGroupSections(variants))
        assertEquals(emptyList<Pair<HomeGroupCategory, List<GroupRow>>>(), homeGroupSections(emptyList()))
    }
}
