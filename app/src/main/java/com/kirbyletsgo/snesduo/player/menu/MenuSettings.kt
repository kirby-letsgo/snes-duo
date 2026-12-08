package com.kirbyletsgo.snesduo.player.menu

import com.kirbyletsgo.snesduo.player.AspectMode
import com.kirbyletsgo.snesduo.saves.SlotInfo
import com.kirbyletsgo.snesduo.settings.GlobalSettings
import com.kirbyletsgo.snesduo.settings.VideoSettings

/** The settings the quick menu shows and changes, as the running player has them. */
data class PlayerSettings(val ffSpeed: Int, val video: VideoSettings) {
    fun menuValues(slots: List<SlotInfo>, safety: List<SlotInfo> = emptyList(), ra: RaMenu? = null): MenuValues =
        MenuValues(ffSpeed, video.aspect, video.integerScale, slots, safety, ra)
}

/**
 * A setting the quick menu changed: [settings] is what the player uses from now on; the subtype says what to store.
 * Fast-forward speed is global; aspect and integer scaling are this game's overrides (Settings › Video sets the
 * defaults).
 */
sealed interface SettingChange {
    val settings: PlayerSettings

    data class FastForward(override val settings: PlayerSettings, val speed: Int) : SettingChange

    data class Aspect(override val settings: PlayerSettings, val mode: AspectMode) : SettingChange

    data class IntegerScale(override val settings: PlayerSettings, val on: Boolean) : SettingChange
}

/** Turns the quick menu's setting effects into setting changes. Pure. */
object MenuSettings {
    /** The change [effect] makes to [current], or null when [effect] isn't a setting. */
    fun change(current: PlayerSettings, effect: MenuEffect): SettingChange? = when (effect) {
        MenuEffect.CycleFastForward -> nextSpeed(current.ffSpeed).let {
            SettingChange.FastForward(current.copy(ffSpeed = it), it)
        }
        MenuEffect.CycleAspect -> current.video.aspect.next().let {
            SettingChange.Aspect(current.copy(video = current.video.copy(aspect = it)), it)
        }
        MenuEffect.ToggleIntegerScale -> (!current.video.integerScale).let {
            SettingChange.IntegerScale(current.copy(video = current.video.copy(integerScale = it)), it)
        }
        else -> null
    }

    /** 2 → 3 → 4 → 2; anything out of range starts again at the slowest. */
    fun nextSpeed(speed: Int): Int {
        val speeds = GlobalSettings.FF_SPEEDS
        return if (speed !in speeds || speed >= speeds.last) speeds.first else speed + 1
    }
}
