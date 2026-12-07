package com.kirbyletsgo.snesduo.player.menu

import com.kirbyletsgo.snesduo.player.AspectMode
import com.kirbyletsgo.snesduo.saves.SlotInfo
import com.kirbyletsgo.snesduo.saves.StateSlots
import com.kirbyletsgo.snesduo.settings.VideoSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MenuSettingsTest {
    private val start = PlayerSettings(2, VideoSettings(AspectMode.FOUR_THREE, integerScale = false))

    @Test
    fun fastForwardCyclesThroughTheGlobalSpeeds() {
        val first = MenuSettings.change(start, MenuEffect.CycleFastForward)
        assertEquals(SettingChange.FastForward(start.copy(ffSpeed = 3), 3), first)
        assertEquals(4, MenuSettings.nextSpeed(3))
        assertEquals(2, MenuSettings.nextSpeed(4))
    }

    @Test
    fun outOfRangeSpeedRestartsAtTheSlowest() {
        assertEquals(2, MenuSettings.nextSpeed(1))
        assertEquals(2, MenuSettings.nextSpeed(9))
    }

    @Test
    fun aspectCyclesAndKeepsTheRest() {
        val change = MenuSettings.change(start, MenuEffect.CycleAspect)
        val expected = start.copy(video = start.video.copy(aspect = AspectMode.PIXEL_PERFECT))
        assertEquals(SettingChange.Aspect(expected, AspectMode.PIXEL_PERFECT), change)
    }

    @Test
    fun integerScaleToggles() {
        val on = MenuSettings.change(start, MenuEffect.ToggleIntegerScale) as SettingChange.IntegerScale
        assertEquals(true, on.on)
        assertEquals(true, on.settings.video.integerScale)
        val off = MenuSettings.change(on.settings, MenuEffect.ToggleIntegerScale) as SettingChange.IntegerScale
        assertEquals(false, off.on)
        assertEquals(start, off.settings)
    }

    @Test
    fun otherEffectsAreNotSettings() {
        listOf(
            MenuEffect.None,
            MenuEffect.Close,
            MenuEffect.SaveState(1),
            MenuEffect.LoadState(1),
            MenuEffect.Reset,
            MenuEffect.Quit
        ).forEach { assertNull(it.toString(), MenuSettings.change(start, it)) }
    }

    @Test
    fun menuValuesCarryTheSettingsAndSlots() {
        val slots = listOf(SlotInfo(1, 5L), SlotInfo(2, null))
        val values = start.copy(ffSpeed = 4).menuValues(slots)
        assertEquals(MenuValues(4, AspectMode.FOUR_THREE, false, slots), values)
        val safety = listOf(SlotInfo(StateSlots.SAFETY, 9L))
        assertEquals(
            MenuValues(4, AspectMode.FOUR_THREE, false, slots, safety),
            start.copy(ffSpeed = 4).menuValues(slots, safety)
        )
    }
}
