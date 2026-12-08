package com.kirbyletsgo.snesduo.achievements

/** One achievement on the quick menu's Achievements page. [group] is rcheevos' bucket label ("Unlocked", …). */
data class AchievementRow(
    val id: Int,
    val points: Int,
    val unlocked: Boolean,
    val group: String,
    val title: String,
    val description: String,
    val progress: String,
    val percent: Float,
    val badgeUrl: String?
)

/** Reads NativeRa.achievements(): nine strings per achievement (see NativeRa). */
object AchievementRows {
    const val FIELDS = 9

    fun parse(flat: Array<String?>): List<AchievementRow> =
        (0 until flat.size / FIELDS).mapNotNull { row(flat, it * FIELDS) }

    private fun row(f: Array<String?>, i: Int): AchievementRow? {
        val id = f[i]?.toIntOrNull() ?: return null
        return AchievementRow(
            id = id,
            points = f[i + 1]?.toIntOrNull() ?: 0,
            unlocked = f[i + 2] == "1",
            group = f[i + 3].orEmpty(),
            title = f[i + 4].orEmpty(),
            description = f[i + 5].orEmpty(),
            progress = f[i + 6].orEmpty(),
            percent = f[i + 7]?.toFloatOrNull() ?: 0f,
            badgeUrl = f[i + 8]
        )
    }
}

/** The two lines of an achievement row. */
object AchievementTexts {
    fun titleLine(row: AchievementRow): String = "${row.title} · ${row.points} points"

    fun detailLine(row: AchievementRow): String = when {
        row.unlocked -> "${row.description} · Unlocked"
        row.progress.isNotBlank() -> "${row.description} · ${row.progress}"
        else -> row.description
    }
}
