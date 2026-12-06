package com.kirbyletsgo.snesduo.controls

import android.view.KeyEvent
import com.kirbyletsgo.snesduo.engine.SnesButtons

/**
 * The scheme as one line: `v=1;b.B=96;…;hk=0;a=1;a.FAST_FORWARD=s104;a.QUICK_SAVE=h103`. `b.*` are SNES buttons,
 * `hk` the hotkey button (0 = none), `a=1` marks that actions follow (so "all unassigned" survives), and each action is
 * `s<key>` (single) or `h<key>` (with the hotkey button). [decode] never throws: whatever is missing or invalid falls
 * back to the defaults, part by part, and actions that break the scheme's rules are dropped.
 */
object ControlSchemeCodec {
    private const val VERSION = "1"

    private val BUTTON_NAMES = linkedMapOf(
        SnesButtons.B to "B", SnesButtons.A to "A", SnesButtons.Y to "Y", SnesButtons.X to "X",
        SnesButtons.L to "L", SnesButtons.R to "R", SnesButtons.START to "START", SnesButtons.SELECT to "SELECT",
        SnesButtons.UP to "UP", SnesButtons.DOWN to "DOWN", SnesButtons.LEFT to "LEFT", SnesButtons.RIGHT to "RIGHT"
    )

    fun encode(scheme: ControlScheme): String = buildList {
        add("v=$VERSION")
        for ((bit, name) in BUTTON_NAMES) add("b.$name=${scheme.buttons.getValue(bit)}")
        add("hk=${scheme.hotkeyButton ?: 0}")
        add("a=1")
        for ((action, binding) in scheme.actions) {
            val kind = if (binding is Binding.WithHotkey) "h" else "s"
            add("a.${action.name}=$kind${binding.keyCode}")
        }
    }.joinToString(";")

    fun decode(text: String?): ControlScheme {
        val fields = text.orEmpty().split(';')
            .mapNotNull { part -> part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }
            .toMap()
        if (fields["v"] != VERSION) return ControlScheme.DEFAULT
        val buttons = decodeButtons(fields) ?: ControlScheme.DEFAULT.buttons
        val hotkey = fields["hk"]?.toIntOrNull()?.takeIf { it > 0 && it != KeyEvent.KEYCODE_BACK }
        val actions = if (fields["a"] == "1") {
            decodeActions(fields, buttons, hotkey)
        } else {
            ControlScheme.DEFAULT.actions.filterValues { allowed(it, buttons, hotkey) }
        }
        return ControlScheme(buttons, hotkey, actions)
    }

    private fun decodeButtons(fields: Map<String, String>): Map<Int, Int>? {
        val out = linkedMapOf<Int, Int>()
        for ((bit, name) in BUTTON_NAMES) {
            val key = fields["b.$name"]?.toIntOrNull()
            if (key == null || key <= 0 || key == KeyEvent.KEYCODE_BACK) return null
            out[bit] = key
        }
        return out.takeIf { it.values.toSet().size == it.size }
    }

    private fun decodeActions(
        fields: Map<String, String>,
        buttons: Map<Int, Int>,
        hotkey: Int?
    ): Map<HotkeyAction, Binding> {
        val out = linkedMapOf<HotkeyAction, Binding>()
        val used = mutableSetOf<Binding>()
        for (action in HotkeyAction.entries) {
            val binding = fields["a.${action.name}"]?.let(::parseBinding) ?: continue
            if (allowed(binding, buttons, hotkey) && used.add(binding)) out[action] = binding
        }
        return out
    }

    private fun parseBinding(raw: String): Binding? {
        val key = raw.drop(1).toIntOrNull() ?: return null
        return when (raw.first()) {
            's' -> Binding.Single(key)
            'h' -> Binding.WithHotkey(key)
            else -> null
        }
    }

    private fun allowed(binding: Binding, buttons: Map<Int, Int>, hotkey: Int?): Boolean {
        val key = binding.keyCode
        if (key <= 0 || key == KeyEvent.KEYCODE_BACK || key == hotkey) return false
        return when (binding) {
            is Binding.Single -> key !in buttons.values
            is Binding.WithHotkey -> hotkey != null
        }
    }
}
