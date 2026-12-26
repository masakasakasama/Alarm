package com.galaxyalarm.ui.edit

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.galaxyalarm.data.entity.AlarmGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Both sound chips of the edit screen must react to a tap, for an existing alarm too. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class SoundModeSelectorTest {
    @get:Rule val rule = createComposeRule()

    private var sound = 0
    private var silentTaps = 0

    private fun show(silent: Boolean) = rule.setContent {
        SoundModeSelector(silent = silent, onSound = { sound++ }, onSilent = { silentTaps++ })
    }

    @Test fun silentCanBeChosenWhileSoundIsSelected() {
        show(silent = false)
        rule.onNodeWithText("音あり").assertIsSelected()
        rule.onNodeWithText("音なし").performClick()
        rule.runOnIdle { assertEquals(1, silentTaps) }
    }

    @Test fun switchingBackToSoundUsesThePreviousGroupOrOffersSoundGroups() {
        val groups = listOf(
            AlarmGroup(id = 1, name = "グループなし"), AlarmGroup(id = 2, name = "音無し"),
            AlarmGroup(id = 3, name = "午前在宅"),
        )
        assertEquals(3L, groups.soundGroupToRestore(3L))
        assertNull(groups.soundGroupToRestore(null))
        assertNull(groups.soundGroupToRestore(2L))
        assertNull(groups.soundGroupToRestore(99L))
        assertEquals(listOf(3L), groups.soundGroupChoices().map { it.id })
    }

    @Test fun soundCanBeChosenWhileSilentIsSelected() {
        show(silent = true)
        rule.onNodeWithText("音なし").assertIsSelected()
        rule.onNodeWithText("音あり").performClick()
        rule.runOnIdle { assertEquals(1, sound) }
    }
}
