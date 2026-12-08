package com.kirbyletsgo.snesduo.ui.achievements

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.kirbyletsgo.snesduo.achievements.RaEvent
import com.kirbyletsgo.snesduo.achievements.RaHttp
import com.kirbyletsgo.snesduo.achievements.RaImages
import com.kirbyletsgo.snesduo.achievements.RaOverlayModel
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AchievementOverlayTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `an unlock shows, then goes after its time, and the next popup follows`() {
        val model = RaOverlayModel()
        val images = RaImages(RaHttp.client())
        compose.mainClock.autoAdvance = false
        compose.setContent { MaterialTheme(colorScheme = darkColorScheme()) { AchievementOverlay(model, images) } }
        model.apply(RaEvent.Unlocked(5501, "Press A", "Hold A", 5, null))
        model.apply(RaEvent.Unlocked(5502, "Press B", "Hold B", 10, null))
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Press A").assertExists()
        compose.onNodeWithText("Hold A · 5 points").assertExists()
        compose.onNodeWithText("Press B").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(RaOverlayModel.POPUP_MS + 100)
        compose.onNodeWithText("Press B").assertExists()
        compose.mainClock.advanceTimeBy(RaOverlayModel.POPUP_MS + 100)
        compose.waitForIdle()
        assertNull(model.state.value.popup)
    }
}
