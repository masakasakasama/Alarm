package com.galaxyalarm.ui.alarms

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.ui.GroupRow
import com.galaxyalarm.ui.theme.GalaxyAlarmTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HomeGroupColumnsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tilesAreStackedVerticallyInThreeCategoryColumns() {
        val mixedNames = listOf(
            "音無し", "ロマ 8:11発", "ホテル 9:05", "ロマ 8:31発",
            "在宅", "ロマ 7:37発", "午前在宅", "起床", "ホテル 9:20",
        )
        val rows = mixedNames.mapIndexed { index, name ->
            GroupRow(AlarmGroup(id = index.toLong() + 1, name = name), 0, 1, null)
        }
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1f)) {
                GalaxyAlarmTheme {
                    Box(Modifier.requiredWidth(330.dp)) {
                        GroupStrip(rows, onOpenGroup = {}, onToggle = { _, _ -> })
                    }
                }
            }
        }
        fun bounds(label: String): Rect =
            composeRule.onNode(
                hasText(label) and SemanticsMatcher.keyNotDefined(SemanticsProperties.Heading),
                useUnmergedTree = true,
            ).fetchSemanticsNode().boundsInRoot

        val silent = bounds("音無し")
        val wake = bounds("起床")
        val romance = listOf("ロマ 8:11発", "ロマ 8:31発", "ロマ 7:37発").map(::bounds)
        val home = bounds("在宅")
        val morning = bounds("午前在宅")
        val hotels = listOf("ホテル 9:05", "ホテル 9:20").map(::bounds)
        composeRule.onNode(hasText("ロマンスカー")).fetchSemanticsNode()
        assertTrue(silent.left == wake.left && silent.center.y < wake.center.y)
        assertTrue(romance.zipWithNext().all { (a, b) -> a.left == b.left && a.center.y < b.center.y })
        assertTrue(silent.left == home.left && home.left == morning.left)
        assertTrue(wake.center.y < home.center.y && home.center.y < morning.center.y)
        assertTrue(silent.left < romance.first().left && romance.first().left < hotels.first().left)
        assertTrue(hotels.first().left == hotels.last().left && hotels.first().center.y < hotels.last().center.y)
    }
}
