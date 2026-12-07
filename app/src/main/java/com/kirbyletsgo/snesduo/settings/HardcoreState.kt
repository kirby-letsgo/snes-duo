package com.kirbyletsgo.snesduo.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether RetroAchievements hardcore is on for the running game. Always false until Plan 6 (RetroAchievements)
 * calls [set]; pack memory writes are refused while it is true.
 */
class HardcoreState {
    private val state = MutableStateFlow(false)
    val on: StateFlow<Boolean> = state.asStateFlow()

    fun set(on: Boolean) {
        state.value = on
    }
}
