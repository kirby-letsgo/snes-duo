// Adapted from gba-duo v1.0.5 (https://github.com/khumam/gba-duo), GPL-3.0-or-later.
package com.kirbyletsgo.snesduo.companion.tree

import androidx.compose.ui.graphics.ImageBitmap
import com.kirbyletsgo.snesduo.companion.Action
import com.kirbyletsgo.snesduo.companion.Actions
import com.kirbyletsgo.snesduo.companion.AtlasRef
import com.kirbyletsgo.snesduo.companion.Binding
import com.kirbyletsgo.snesduo.companion.PixelImage
import com.kirbyletsgo.snesduo.companion.ScopedValues
import com.kirbyletsgo.snesduo.companion.Widget
import com.kirbyletsgo.snesduo.companion.WidgetMeta
import com.kirbyletsgo.snesduo.companion.ZoomSpec
import com.kirbyletsgo.snesduo.companion.style.ComputedStyle
import com.kirbyletsgo.snesduo.companion.style.CssParser
import com.kirbyletsgo.snesduo.companion.style.CssWarning
import com.kirbyletsgo.snesduo.companion.style.Declaration
import com.kirbyletsgo.snesduo.companion.style.PseudoState
import com.kirbyletsgo.snesduo.companion.style.StyleNode
import com.kirbyletsgo.snesduo.companion.style.StyleResolver
import com.kirbyletsgo.snesduo.companion.style.Stylesheet
import java.util.Locale

/**
 * The companion screen's model: the pack's [Widget] tree turned into
 * [CompanionNode]s, styled with CSS (the app's built-in stylesheet, then the
 * pack's, then each widget's inline styles), and kept up to date from game
 * snapshots. Each [update] re-runs bindings and re-resolves only the nodes whose
 * classes, states or bound styles changed; the Compose UI just reads the result.
 *
 * It also holds the UI state (`$ui.*`): which page each `pages` widget shows and
 * whatever taps `set`. Taps run their widget's `onClick` actions here; a `call`
 * goes to [onCall], and every UI state change is reported to [onUiChange] (so the
 * pack script sees it as `ui`).
 *
 * Platform-neutral: images come from [loadImage] (an `asset:` path or a `gfx:`
 * sprite key; null if not available yet). Main thread only.
 */
class CompanionTree(
    rootWidget: Widget,
    builtIn: List<Stylesheet> = emptyList(),
    pack: List<Stylesheet> = emptyList(),
    private val loadImage: (String) -> ImageBitmap? = { null },
    /** Turns a [PixelImage] (a `cells` grid) into a bitmap; null where there's no platform (pure tests). */
    private val rasterize: (PixelImage) -> ImageBitmap? = { null }
) {
    private val resolver = StyleResolver(builtIn, pack)
    private val dirty = LinkedHashSet<CompanionNode>()

    private val uiState = LinkedHashMap<String, Any?>()

    /** The zoomable boxes' specs by UI key, so the `zoom` action knows each one's limits. */
    private val zoomSpecs = HashMap<String, ZoomSpec>()
    private val history = HashMap<String, ArrayDeque<String>>()
    private val initialPages = HashMap<String, String>()
    private var snapshot: Any? = null

    /** Called with a script action to run (`call`), after any UI state change from the same tap. */
    var onCall: (name: String, args: List<Any?>) -> Unit = { _, _ -> }

    /** Called with the new UI state whenever it changes. */
    var onUiChange: (Map<String, Any?>) -> Unit = {}

    val root: CompanionNode = inflate(rootWidget, parent = null)

    /** The current UI state (`$ui.*`): page names and values set by taps. */
    val ui: Map<String, Any?> get() = LinkedHashMap(uiState)

    /** Problems found while resolving styles (e.g. a `var()` with no value). */
    val warnings: Collection<String> get() = resolver.warnings

    val fontFaces get() = resolver.fontFaces

    init {
        markDirty(root)
        flush()
    }

    /** Applies a snapshot (the pack's values as a `Map<String, Any?>`); bindings also see `ui`. */
    fun update(context: Any?) {
        snapshot = context
        rebind()
    }

    /**
     * Applies a snapshot built from the pack's `update()`. If the script returned a top-level
     * `ui` entry (one action table or a list, like an `onClick` minus `call`), it's run after
     * the data, e.g. `ui = { navigate = "battle" }` when the game enters a battle. Navigating
     * to the page already shown, or setting a key to its current value, changes nothing, so a
     * script can return the same `ui` every tick. `ui` never reaches the bindings as data —
     * `$ui.*` is always the UI state.
     */
    fun updateFromScript(values: Map<String, Any?>, warnings: MutableList<String> = mutableListOf()) {
        val uiActions = values[UI_KEY]
        update(if (UI_KEY in values) values - UI_KEY else values)
        if (uiActions != null) {
            heldScriptUi.addLast(uiActions)
            while (heldScriptUi.size > MAX_HELD_SCRIPT_UI) heldScriptUi.removeFirst()
        }
        // Politeness: the player tapped, dropped or typed a moment ago, so the game doesn't get to switch pages yet.
        if (clock() - lastInteractionAt < POLITE_MS) return
        while (heldScriptUi.isNotEmpty()) perform(Actions.parseScriptResult(heldScriptUi.removeFirst(), warnings))
    }

    /** Milliseconds on a monotonic clock; tests replace it. */
    var clock: () -> Long = { System.nanoTime() / NANOS_PER_MILLI }

    private var lastInteractionAt = Long.MIN_VALUE / 2
    private val heldScriptUi = ArrayDeque<Any?>()

    /** The player tapped [node]: runs its `onClick` (if any) and holds back script page switches for a while. */
    fun tap(node: CompanionNode) {
        val onClick = node.onClick ?: return
        noteInteraction()
        onClick()
    }

    /** The player is using the companion (tap, drag-drop, text entry): script page switches wait [POLITE_MS]. */
    private fun noteInteraction() {
        lastInteractionAt = clock()
    }

    private fun rebind() {
        updateNode(root, withUi(snapshot))
        flush()
    }

    private fun withUi(context: Any?): Any? {
        val ui = LinkedHashMap(uiState)
        return when (context) {
            is Map<*, *> -> LinkedHashMap<Any?, Any?>(context).apply { put(UI_KEY, ui) }
            null -> mapOf(UI_KEY to ui)
            else -> context
        }
    }

    /**
     * Runs [actions]: from a tap (with the tapped widget's binding [context]) or
     * returned by a script action (no context). UI changes apply at once.
     */
    fun perform(actions: List<Action>, context: Any? = null) {
        var changed = false
        val calls = mutableListOf<Action.Call>()
        fun setUi(key: String, value: Any?) {
            if (key in uiState && uiState[key] == value) return
            uiState[key] = value
            changed = true
        }
        for (action in actions) {
            when (action) {
                is Action.Set -> for ((key, value) in action.values) setUi(key, actionValue(value, context))
                is Action.Navigate -> {
                    val page = Binding.interpolate(action.page, context)
                    val current = uiState[action.state]?.toString()
                    if (page != current) {
                        if (current != null) {
                            val stack = history.getOrPut(action.state) { ArrayDeque() }
                            stack.addLast(current)
                            if (stack.size > MAX_HISTORY) stack.removeFirst()
                        }
                        setUi(action.state, page)
                    }
                }
                is Action.Back -> {
                    val previous = history[action.state]?.removeLastOrNull() ?: initialPages[action.state]
                    if (previous != null) setUi(action.state, previous)
                }
                is Action.Call -> calls += Action.Call(action.name, action.args.map { actionValue(it, context) })
                is Action.Zoom -> {
                    val spec = zoomSpecs[action.state] ?: ZoomSpec(state = action.state)
                    val current = (uiState[action.state] as? Number)?.toFloat() ?: spec.min
                    val next = when (action.step) {
                        "in" -> current * ZOOM_STEP
                        "out" -> current / ZOOM_STEP
                        else -> spec.min
                    }.coerceIn(spec.min, spec.max)
                    setUi(action.state, (next * 100f).toInt() / 100f)
                }
            }
        }
        if (changed) {
            rebind()
            onUiChange(ui)
        }
        for (call in calls) onCall(call.name, call.args)
    }

    /** A whole-string `{path}` keeps the bound value's type (e.g. `{@index}` stays a number). */
    private fun actionValue(value: Any?, context: Any?): Any? {
        if (value !is String) return value
        val whole = WHOLE_BINDING.matchEntire(value) ?: return Binding.interpolate(value, context)
        return Binding.resolve(whole.groupValues[1], context)
    }

    /** The screen's size in CSS px, for `vw`/`vh`. */
    fun setViewport(width: Float, height: Float) {
        if (width == resolver.viewportWidth && height == resolver.viewportHeight) return
        resolver.viewportWidth = width
        resolver.viewportHeight = height
        markDirty(root)
        flush()
    }

    /** For `:pressed`. */
    fun setPressed(node: CompanionNode, pressed: Boolean) = setState(node, PseudoState.PRESSED, pressed)

    // ---- building ---------------------------------------------------------------

    @Suppress("CyclomaticComplexMethod") // one flat branch per widget type
    private fun typeName(widget: Widget): String = when (widget) {
        is Widget.Column -> "column"
        is Widget.Row -> "row"
        is Widget.Tabs -> "tabs"
        is Widget.Pages -> "pages"
        is Widget.Button -> "button"
        is Widget.Text -> "text"
        is Widget.Bar -> "bar"
        is Widget.Pips -> "pips"
        is Widget.Cells -> "cells"
        is Widget.Image -> "image"
        is Widget.Spacer -> "spacer"
        is Widget.ItemList -> "list"
        is Widget.Input -> "input"
        is Widget.Box -> "box"
    }

    private fun attach(node: CompanionNode, parent: CompanionNode?) {
        node.parent = parent
        parent?.let {
            it.children += node
            it.style.add(node.style)
        }
    }

    /** A generated part (bar fill, tab, ...): named by type and by a class of the same name. */
    private fun part(
        parent: CompanionNode,
        type: String,
        kind: CompanionNode.Kind,
        countsAsSibling: Boolean = true
    ): CompanionNode {
        val node =
            CompanionNode(StyleNode(type, staticClasses = setOf(type), countsAsSibling = countsAsSibling), kind, null)
        attach(node, parent)
        return node
    }

    private fun inflate(widget: Widget, parent: CompanionNode?): CompanionNode {
        val meta = widget.meta
        val defaults = if (widget is Widget.Box && widget.legacyChild) LEGACY_BOX_DEFAULTS else emptyList()
        val node =
            CompanionNode(
                StyleNode(typeName(widget), meta.id, meta.classes, defaults, meta.inline),
                CompanionNode.Kind.WIDGET,
                widget
            )
        attach(node, parent)
        bindCommon(node, widget)
        if (meta.onClick.isNotEmpty()) bindClick(node, meta.onClick)
        if (meta.draggable || meta.onDrop.isNotEmpty()) bindDragDrop(node, meta)
        meta.zoom?.let { bindZoom(node, it) }

        when (widget) {
            is Widget.Column -> widget.children.forEach { inflate(it, node) }
            is Widget.Row -> widget.children.forEach { inflate(it, node) }
            is Widget.Box -> widget.children.forEach { inflate(it, node) }
            is Widget.Button -> widget.children.forEach { inflate(it, node) }
            is Widget.Text -> {
                // Placeholders render empty until the first snapshot instead of showing "{hp}".
                node.text = Binding.interpolate(widget.text, null)
                node.bindings += { ctx -> node.text = Binding.interpolate(widget.text, ctx) }
            }
            is Widget.Image -> bindImage(node, widget.src)
            is Widget.Spacer -> Unit
            is Widget.Bar -> buildBar(node, widget)
            is Widget.Pips -> buildPips(node, widget)
            is Widget.Cells -> buildCells(node, widget)
            is Widget.ItemList -> buildList(node, widget)
            is Widget.Input -> buildInput(node, widget)
            is Widget.Tabs -> buildTabs(node, widget)
            is Widget.Pages -> buildPages(node, widget)
        }
        return node
    }

    private fun bindCommon(node: CompanionNode, widget: Widget) {
        widget.visibleIf?.let { path ->
            node.bindings += { ctx -> node.hiddenByBinding = !Binding.isTruthy(Binding.resolve(path, ctx)) }
        }
        val meta = widget.meta
        if (meta.classIf.isNotEmpty()) {
            node.bindings += { ctx ->
                val classes = meta.classIf.filter { (_, path) -> Binding.isTruthy(Binding.resolve(path, ctx)) }.keys
                if (classes != node.style.dynamicClasses) {
                    node.style.dynamicClasses = classes
                    markDirty(node)
                }
            }
        }
        if (meta.bindStyle.isNotEmpty()) {
            node.bindings += { ctx ->
                val ignored = mutableListOf<CssWarning>()
                val declarations = meta.bindStyle.mapNotNull { (property, template) ->
                    CssParser.declaration(property, Binding.interpolate(template, ctx), null, "bindStyle", ignored)
                }
                setBound(node, declarations)
            }
        }
    }

    private fun bindZoom(node: CompanionNode, spec: ZoomSpec) {
        zoomSpecs[spec.state] = spec
        val zoom = ZoomState(spec) { scale -> setUiValue(spec.state, scale) }
        node.zoom = zoom
        node.bindings += { _ -> zoom.setTarget((uiState[spec.state] as? Number)?.toFloat() ?: spec.min) }
    }

    private fun bindClick(node: CompanionNode, actions: List<Action>) {
        var context: Any? = null
        node.bindings += { ctx -> context = ctx }
        node.onClick = { perform(actions, context) }
    }

    /** The binding context of a drop: the dragged payload as `{drag}`, then the drop target's own data. */
    private fun dropContext(payload: Any?, target: Any?): Any? =
        ScopedValues(item = mapOf("drag" to payload), index = (target as? ScopedValues)?.index ?: 0, root = target)

    private fun bindDragDrop(node: CompanionNode, meta: WidgetMeta) {
        var context: Any? = null
        node.bindings += { ctx ->
            context = ctx
            if (meta.draggable) node.draggable = meta.dragIf?.let { Binding.isTruthy(Binding.resolve(it, ctx)) } ?: true
        }
        if (meta.draggable) node.dragPayload = { payloadValue(meta.drag, context) }
        if (meta.onDrop.isNotEmpty()) {
            node.onDrop = { payload ->
                noteInteraction()
                perform(meta.onDrop, dropContext(payload, context))
            }
        }
    }

    /** A drag payload with its `{binding}` placeholders resolved, inside objects and lists too. */
    private fun payloadValue(value: Any?, context: Any?): Any? = when (value) {
        is Map<*, *> -> value.entries.associate { (k, v) -> k to payloadValue(v, context) }
        is List<*> -> value.map { payloadValue(it, context) }
        else -> actionValue(value, context)
    }

    /** For `:dragging` (the widget being dragged). */
    fun setDragging(node: CompanionNode, dragging: Boolean) {
        if (dragging) noteInteraction()
        setState(node, PseudoState.DRAGGING, dragging)
    }

    /** For `:drop-over` (the widget a drag is over, if it takes drops). */
    fun setDropOver(node: CompanionNode, over: Boolean) = setState(node, PseudoState.DROP_OVER, over)

    private fun setState(node: CompanionNode, state: PseudoState, on: Boolean) {
        val states = if (on) node.style.states + state else node.style.states - state
        if (states == node.style.states) return
        node.style.states = states
        markDirty(node)
        flush()
    }

    private fun buildInput(node: CompanionNode, widget: Widget.Input) {
        var context: Any? = null
        val input = InputState(
            placeholder = widget.placeholder,
            maxLength = widget.maxLength,
            onChange = { text ->
                noteInteraction()
                setUiValue(widget.state, text.take(widget.maxLength))
            },
            onSubmit = { text ->
                noteInteraction()
                val target = context
                perform(
                    widget.onSubmit,
                    ScopedValues(
                        item = mapOf("text" to text),
                        index =
                        (target as? ScopedValues)?.index ?: 0,
                        root = target
                    )
                )
            }
        )
        input.text = uiState[widget.state]?.toString().orEmpty()
        node.input = input
        node.bindings += { ctx ->
            context = ctx
            input.text = uiState[widget.state]?.toString().orEmpty()
        }
    }

    /** Sets one UI key to [value] as it is (no `{binding}` expansion: this is what the player typed). */
    private fun setUiValue(key: String, value: Any?) {
        if (key in uiState && uiState[key] == value) return
        uiState[key] = value
        rebind()
        onUiChange(ui)
    }

    private fun setBound(node: CompanionNode, declarations: List<Declaration>) {
        if (declarations != node.style.bound) {
            node.style.bound = declarations
            markDirty(node)
        }
    }

    // ---- images -----------------------------------------------------------------

    private fun bindImage(node: CompanionNode, src: String) {
        when {
            src.startsWith("asset:") || src.startsWith(AtlasRef.PREFIX) -> showImage(node, src)
            // A literal sprite key only exists once the pack's script has decoded it, so keep trying until it does.
            src.startsWith("gfx:") -> node.bindings += { _ -> showImage(node, src) }
            src.startsWith("$") -> {
                val path = src.removePrefix("$")
                node.bindings += { ctx -> showImage(node, Binding.resolve(path, ctx) as? String) }
            }
        }
    }

    private fun showImage(node: CompanionNode, key: String?) {
        if (key == node.imageKey && (node.image != null || key == null)) return
        node.imageKey = key
        node.image = key?.let(loadImage)
    }

    // ---- bar ------------------------------------------------------------------------

    private fun buildBar(node: CompanionNode, widget: Widget.Bar) {
        val fill = part(node, "fill", CompanionNode.Kind.FILL)
        val label = widget.label?.let { template ->
            part(node, "label", CompanionNode.Kind.LABEL).also { it.text = Binding.interpolate(template, null) }
        }
        setBound(fill, listOf(Declaration("width", "0%")))
        node.bindings += { ctx ->
            val value = Binding.asDouble(Binding.resolve(widget.valueKey, ctx))
            val max = widget.maxKey?.let { Binding.asDouble(Binding.resolve(it, ctx)) } ?: widget.max
            val fraction = if (max > 0.0) (value / max).coerceIn(0.0, 1.0) else 0.0
            setBound(fill, listOf(Declaration("width", String.format(Locale.ROOT, "%.3f%%", fraction * 100))))
            if (label != null && widget.label != null) label.text = Binding.interpolate(widget.label, ctx)
        }
    }

    // ---- pips -------------------------------------------------------------------------

    /** One part per pip, rebuilt only when the count changes; each update switches classes and icons. */
    private fun buildPips(node: CompanionNode, widget: Widget.Pips) {
        node.managesChildren = true
        val pips = mutableListOf<CompanionNode>()
        node.bindings += { ctx ->
            val value = Binding.asLong(Binding.resolve(widget.valueKey, ctx))
            val max = widget.maxKey?.let { Binding.asLong(Binding.resolve(it, ctx)) } ?: widget.max.toLong()
            // Clamped first, so a huge bound value (Long.MAX_VALUE) can't overflow the rounding below.
            val capped = max.coerceIn(0L, Widget.Pips.MAX_PIPS.toLong() * widget.per)
            val count = ((capped + widget.per - 1) / widget.per).toInt()
            if (count != pips.size) {
                pips.forEach { remove(it) }
                pips.clear()
                repeat(count) {
                    pips += part(node, "pip", CompanionNode.Kind.PIP).also { it.drawsImage = widget.icon != null }
                }
                markDirty(node)
            }
            val filled = value.coerceIn(0L, capped) // likewise for `value - i * per`
            pips.forEachIndexed { i, pip -> showPip(pip, widget, filled - i.toLong() * widget.per) }
        }
    }

    private fun showPip(pip: CompanionNode, widget: Widget.Pips, filled: Long) {
        val classes = when {
            filled >= widget.per -> PIP_FULL
            filled <= 0 -> PIP_EMPTY
            else -> setOf("part", "q${(filled * 4 / widget.per).coerceIn(1, 3)}")
        }
        if (classes != pip.style.dynamicClasses) {
            pip.style.dynamicClasses = classes
            markDirty(pip)
        }
        if (widget.icon != null) {
            val icon = when {
                filled >= widget.per -> widget.icon
                filled <= 0 -> widget.iconEmpty
                else -> widget.iconPart ?: widget.icon
            }
            showImage(pip, icon)
        }
    }

    private fun buildCells(node: CompanionNode, widget: Widget.Cells) {
        node.drawsImage = true
        var shown: String? = null
        node.bindings += { ctx ->
            val cells = Binding.resolve(widget.valueKey, ctx) as? String ?: ""
            if (cells != shown) {
                shown = cells
                node.image = cellsImage(cells, widget.columns, widget.palette)?.let(rasterize)
            }
        }
    }

    // ---- list -----------------------------------------------------------------------

    /**
     * Data-driven repeat. Unkeyed: rebuilds item nodes only when the list's length changes, otherwise re-binds each
     * by index. Keyed (`key`): nodes are matched to items by key and moved, so reordering keeps each row's node.
     */
    private fun buildList(node: CompanionNode, widget: Widget.ItemList) {
        node.managesChildren = true
        val empty = part(node, "empty", CompanionNode.Kind.EMPTY, countsAsSibling = false)
        empty.text = widget.emptyText.orEmpty()
        empty.hiddenByBinding = true // the binding below decides on the first update
        val items = mutableListOf<CompanionNode>()
        val byKey = HashMap<Any, CompanionNode>()
        node.bindings += { ctx ->
            // Items resolve against the current list item first, then the snapshot root,
            // so a nested list can iterate its parent item's own list (e.g. `$moves`).
            val snapshotRoot = if (ctx is ScopedValues) ctx.root else ctx
            val values = Binding.asList(Binding.resolve(widget.itemsPath, ctx))
            val keyPath = widget.key
            if (keyPath != null) {
                syncKeyed(node, widget, keyPath, values, snapshotRoot, byKey, items)
            } else if (values.size != items.size) {
                for (item in items) remove(item)
                items.clear()
                repeat(values.size) { items += inflate(widget.template, node) }
                markDirty(node)
            }
            empty.hiddenByBinding = !(values.isEmpty() && widget.emptyText != null)
            items.forEachIndexed { index, item ->
                updateNode(item, ScopedValues(item = values.getOrNull(index), index = index, root = snapshotRoot))
            }
        }
    }

    /** Puts [items] in the order of [values]' keys: reuses nodes by key, inflates new keys, removes vanished ones. */
    private fun syncKeyed(
        node: CompanionNode,
        widget: Widget.ItemList,
        keyPath: String,
        values: List<Any?>,
        root: Any?,
        byKey: MutableMap<Any, CompanionNode>,
        items: MutableList<CompanionNode>
    ) {
        // Keys are the bound text; an empty or repeated one falls back to an [IndexKey], which no text can equal
        // (bound strings may hold any character, NUL included, so no string prefix would be safe).
        val keys = LinkedHashSet<Any>()
        values.forEachIndexed { index, value ->
            val raw = Binding.interpolate("{$keyPath}", ScopedValues(item = value, index = index, root = root))
            keys += if (raw.isEmpty() || raw in keys) IndexKey(index) else raw
        }
        for (key in byKey.keys - keys) byKey.remove(key)?.let { remove(it) }
        val ordered = keys.map { key -> byKey.getOrPut(key) { inflate(widget.template, node) } }
        if (ordered == items) return
        for (item in ordered) {
            node.children.remove(item)
            node.style.remove(item.style)
        }
        for (item in ordered) {
            node.children += item
            node.style.add(item.style)
        }
        items.clear()
        items += ordered
        markDirty(node)
    }

    private fun remove(node: CompanionNode) {
        val parent = node.parent ?: return
        fun forget(n: CompanionNode) {
            dirty.remove(n)
            n.children.forEach { forget(it) }
        }
        forget(node)
        parent.children.remove(node)
        parent.style.remove(node.style)
        node.parent = null
    }

    // ---- tabs -----------------------------------------------------------------------

    private fun buildTabs(node: CompanionNode, widget: Widget.Tabs) {
        val bar = part(node, "tab-bar", CompanionNode.Kind.TAB_BAR)
        val content = part(node, "tab-content", CompanionNode.Kind.TAB_CONTENT)
        val labels = widget.tabs.map { tab -> part(bar, "tab", CompanionNode.Kind.TAB).also { it.text = tab.title } }
        val panels = widget.tabs.map { inflate(it.child, content) }
        fun select(index: Int) {
            labels.forEachIndexed { i, label ->
                label.style.states =
                    if (i == index) label.style.states + PseudoState.ACTIVE else label.style.states - PseudoState.ACTIVE
            }
            panels.forEachIndexed { i, panel -> panel.hiddenBySwitch = i != index }
            markDirty(node)
        }
        labels.forEachIndexed { i, label ->
            label.onClick = {
                select(i)
                flush()
            }
        }
        select(0)
    }

    // ---- pages ----------------------------------------------------------------------

    private fun buildPages(node: CompanionNode, widget: Widget.Pages) {
        initialPages.putIfAbsent(widget.state, widget.initial)
        if (widget.state !in uiState) uiState[widget.state] = widget.initial
        val panels = widget.pages.map { inflate(it.child, node) }
        fun show(name: String?) {
            // An unknown page name (e.g. a typo in a `set`) shows the initial page.
            val index = widget.pages.indexOfFirst { it.name == name }.takeIf { it >= 0 }
                ?: widget.pages.indexOfFirst { it.name == widget.initial }
            panels.forEachIndexed { i, panel -> panel.hiddenBySwitch = i != index }
        }
        show(widget.initial)
        node.bindings += { _ -> show(uiState[widget.state]?.toString()) }
    }

    // ---- updating and styling -------------------------------------------------

    private fun updateNode(node: CompanionNode, context: Any?) {
        for (binding in node.bindings) binding(context)
        if (node.managesChildren) return
        for (child in node.children.toList()) updateNode(child, context)
    }

    private fun markDirty(node: CompanionNode) {
        dirty += node
    }

    /** Re-resolves the styles of every dirty node's subtree (descendants inherit and match on ancestors). */
    private fun flush() {
        if (dirty.isEmpty()) return
        val tops = dirty.filter { node -> generateSequence(node.parent) { it.parent }.none { it in dirty } }
        dirty.clear()
        for (node in tops) {
            if (node !== root && node.parent == null) continue // removed meanwhile
            resolveSubtree(node, node.parent?.computed)
        }
    }

    private fun resolveSubtree(node: CompanionNode, parentStyle: ComputedStyle?) {
        val style = resolver.resolve(node.style, parentStyle)
        if (style != node.computed) node.computed = style // equal styles don't recompose
        for (child in node.children.toList()) resolveSubtree(child, style)
    }

    companion object {
        /** The snapshot key bindings read UI state from (`$ui.page`). */
        const val UI_KEY = "ui"

        /** One `zoom: in` / `out` step. */
        const val ZOOM_STEP = 1.5f
        private const val MAX_HISTORY = 32

        /** How long after a tap the script's own `ui` page switches wait. */
        const val POLITE_MS = 4_000L

        /** Script `ui` entries kept while waiting (oldest dropped). */
        private const val MAX_HELD_SCRIPT_UI = 8
        private val PIP_FULL = setOf("full")
        private val PIP_EMPTY = setOf("empty")

        /** A keyed list's fallback key for item [index] (empty or repeated key): never equal to a bound string. */
        private data class IndexKey(val index: Int)

        /** The bitmap for a `cells` string, or null when it's empty. */
        internal fun cellsImage(cells: String, columns: Int, palette: Map<Char, Int>): PixelImage? {
            if (cells.isEmpty()) return null
            val count = minOf(cells.length, columns * Widget.Cells.MAX_ROWS)
            val rows = (count + columns - 1) / columns
            val argb = IntArray(columns * rows)
            for (i in 0 until count) argb[i] = palette[cells[i]] ?: 0
            return PixelImage(columns, rows, argb)
        }
        private const val NANOS_PER_MILLI = 1_000_000L
        private val WHOLE_BINDING = Regex("^\\{([^{}]+)\\}$")

        /** The original single-`child` box: a frame around its child that doesn't stretch in its parent. */
        private val LEGACY_BOX_DEFAULTS = listOf(
            Declaration("display", "stack"),
            Declaration("place-items", "stretch"),
            Declaration("align-self", "flex-start")
        )
    }
}
