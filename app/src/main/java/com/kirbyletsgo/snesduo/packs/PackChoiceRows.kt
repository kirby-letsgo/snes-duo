package com.kirbyletsgo.snesduo.packs

import com.kirbyletsgo.snesduo.companion.PackChoices
import com.kirbyletsgo.snesduo.companion.PackManifest

/**
 * One radio row of the companion-pack chooser: [value] is what game_settings.packId becomes. [deletable]: the row
 * offers "Delete pack" (installed packs only).
 */
data class PackChoiceRow(val label: String, val value: String?, val section: String?, val deletable: Boolean = false)

object PackChoiceRows {
    const val MADE_FOR = "Made for this game"
    const val MAY_WORK = "May work (same header title)"
    const val OTHERS = "Other packs (not made for this game)"

    /**
     * [canDelete] is the seam for Plan 5's bundled packs (which get "Reinstall" instead of being plainly deletable);
     * every installed pack can be deleted until then.
     */
    fun build(choices: PackChoices, canDelete: (PackManifest) -> Boolean = { true }): List<PackChoiceRow> = buildList {
        add(PackChoiceRow(automaticLabel(choices), null, null))
        add(PackChoiceRow("No companion", PACK_NONE, null))
        choices.exact.forEach { add(PackChoiceRow(label(it), it.id, MADE_FOR, canDelete(it))) }
        choices.mayWork.forEach { add(PackChoiceRow(label(it), it.id, MAY_WORK, canDelete(it))) }
        choices.others.forEach { add(PackChoiceRow(label(it), it.id, OTHERS, canDelete(it))) }
    }

    /** How a title-only match is described, in the chooser and on the companion screen. */
    const val ANOTHER_VERSION = "made for another version, may not be accurate"

    /** What "Automatic" picks; a title match says it was made for another version of the game. */
    fun automaticLabel(choices: PackChoices): String {
        val pick = choices.automatic ?: return "Automatic (none found)"
        if (choices.automaticByTitle) return "Automatic → ${pick.name} ($ANOTHER_VERSION)"
        return "Automatic (${pick.name})"
    }

    fun label(manifest: PackManifest): String =
        "${manifest.name} ${manifest.version}" + if (manifest.canWriteMemory) " · can change the game" else ""

    /** The row to mark: the stored choice, or automatic when it names a pack that's no longer installed. */
    fun selected(rows: List<PackChoiceRow>, packId: String?): String? =
        if (packId == null || rows.any { it.value == packId }) packId else null
}
