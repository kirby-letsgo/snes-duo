package com.kirbyletsgo.snesduo.player.menu

import com.kirbyletsgo.snesduo.achievements.AchievementRow

/** The running game's RetroAchievements as the quick menu shows them; [presence] is the rich presence line. */
data class RaMenu(val summary: String, val presence: String, val rows: List<AchievementRow>)
