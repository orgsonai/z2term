package com.zerotoship.z2term.automation

import android.app.Dialog
import android.content.Context
import android.text.InputType
import android.text.InputFilter
import android.view.View
import android.widget.*
import androidx.core.widget.doAfterTextChanged
import com.zerotoship.z2term.R
import com.zerotoship.z2term.edge.AppCatalog

/** A single source line is replaced only after Apply. The shared editor retains the form draft. */
internal object ActionStepEditor {
    private data class Kind(val verb: String, val label: Int, val fields: List<Int>, val defaults: List<String>)
    private val kinds = listOf(
        Kind("repeat", R.string.action_edit_add_repeat, listOf(R.string.action_block_count), listOf("3")),
        Kind("if", R.string.action_edit_add_branch, listOf(R.string.action_block_condition), listOf("charging")),
        Kind("try", R.string.action_edit_add_try, emptyList(), emptyList()),
        Kind("click", R.string.action_ui_click, listOf(R.string.action_ui_selector), listOf("text=")),
        Kind("tap ui", R.string.action_edit_tap_ui, listOf(R.string.action_ui_selector), listOf("text=")),
        Kind("type", R.string.action_edit_input, listOf(R.string.action_edit_type_text), listOf("")),
        Kind("enter", R.string.action_edit_enter, emptyList(), emptyList()),
        Kind("long-click", R.string.action_ui_hold, listOf(R.string.action_ui_selector), listOf("text=")),
        Kind("wait-ui", R.string.action_ui_wait, listOf(R.string.action_edit_ms, R.string.action_ui_selector), listOf("5000", "text=")),
        Kind("wait-until", R.string.action_edit_wait_until, listOf(R.string.action_edit_ms, R.string.action_block_condition), listOf("5000", "ui text=")),
        Kind("wait-while", R.string.action_edit_wait_while, listOf(R.string.action_edit_ms, R.string.action_block_condition), listOf("5000", "ui text=")),
        Kind("set", R.string.action_edit_set, listOf(R.string.action_edit_variable, R.string.action_edit_variable_value), listOf("count", "0")),
        Kind("add", R.string.action_edit_add_variable, listOf(R.string.action_edit_variable, R.string.action_edit_variable_number), listOf("count", "1")),
        Kind("read-colors", R.string.action_edit_read_colors, listOf(R.string.action_edit_variable, R.string.action_edit_color_points), listOf("colors", "")),
        Kind("call", R.string.action_edit_call, listOf(R.string.action_edit_macro_name, R.string.action_edit_call_args), listOf("", "")),
        Kind("launch", R.string.action_edit_launch, listOf(R.string.action_edit_package), listOf("")),
        Kind("target", R.string.action_edit_target, listOf(R.string.action_edit_package), listOf("")),
        Kind("wait", R.string.action_edit_wait, listOf(R.string.action_edit_ms), listOf("800")),
        Kind("key", R.string.action_edit_key, listOf(R.string.action_edit_key), listOf("back")),
        Kind("tap", R.string.action_edit_tap, listOf(R.string.action_edit_unit, R.string.action_edit_x, R.string.action_edit_y), listOf("percent", "50", "50")),
        Kind("long-press", R.string.action_edit_hold, listOf(R.string.action_edit_unit, R.string.action_edit_x, R.string.action_edit_y, R.string.action_edit_ms), listOf("percent", "50", "50", "700")),
        Kind("swipe", R.string.action_edit_swipe, listOf(R.string.action_edit_unit, R.string.action_edit_x, R.string.action_edit_y, R.string.action_edit_x2, R.string.action_edit_y2, R.string.action_edit_ms, R.string.action_edit_easing), listOf("percent", "50", "75", "50", "25", "450", "linear")),
        Kind("double-tap", R.string.action_edit_double_tap, listOf(R.string.action_edit_unit, R.string.action_edit_x, R.string.action_edit_y, R.string.action_edit_tap_gap), listOf("percent", "50", "50", "100")),
        Kind("pinch-in", R.string.action_edit_pinch_in, listOf(R.string.action_edit_unit, R.string.action_edit_center_x, R.string.action_edit_center_y, R.string.action_edit_span_start, R.string.action_edit_span_end, R.string.action_edit_ms, R.string.action_edit_easing), listOf("percent", "50", "50", "60", "20", "450", "linear")),
        Kind("pinch-out", R.string.action_edit_pinch_out, listOf(R.string.action_edit_unit, R.string.action_edit_center_x, R.string.action_edit_center_y, R.string.action_edit_span_start, R.string.action_edit_span_end, R.string.action_edit_ms, R.string.action_edit_easing), listOf("percent", "50", "50", "20", "60", "450", "linear")),
        Kind("swipe-two", R.string.action_edit_swipe_two, listOf(R.string.action_edit_unit, R.string.action_edit_x, R.string.action_edit_y, R.string.action_edit_x2, R.string.action_edit_y2, R.string.action_edit_offset_x, R.string.action_edit_offset_y, R.string.action_edit_ms, R.string.action_edit_easing), listOf("percent", "35", "75", "35", "25", "30", "0", "450", "linear")),
        Kind("drag", R.string.action_edit_drag, listOf(R.string.action_edit_unit, R.string.action_edit_step_ms, R.string.action_edit_points), listOf("percent", "100", "")),
        Kind("touch", R.string.action_record_step_title, listOf(R.string.action_edit_unit, R.string.action_edit_path_data), listOf("percent", "")),
        Kind("swipe-path", R.string.action_edit_path, listOf(R.string.action_edit_unit, R.string.action_edit_path_data), listOf("percent", "")),
        Kind("swipe-two-path", R.string.action_edit_two_path, listOf(R.string.action_edit_unit, R.string.action_edit_path_data), listOf("percent", "")),
        Kind("scroll", R.string.action_edit_scroll, listOf(R.string.action_edit_speed, R.string.action_edit_ms, R.string.action_edit_window_x, R.string.action_edit_window_y), listOf("-600", "2000", "50", "50")),
        Kind("command", R.string.action_edit_command, listOf(R.string.action_edit_command), listOf("")),
        Kind("run-output", R.string.action_edit_run_output, listOf(R.string.action_edit_command), listOf("")),
    )

    private fun Float.round3(): String =
        java.math.BigDecimal(toString()).setScale(3, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    /** `tap ui …` は座標の `tap` と別の種類 (1.0.189)。 */
    private fun verbOf(line: String): String {
        val words = line.trim().split(Regex("\\s+"))
        return if (words.first() == "tap" && words.getOrNull(1) == "ui") "tap ui" else words.first()
    }

    fun supports(line: String): Boolean {
        val words = ActionDefinition.splitExact(line.trim().split(Regex("\\s+"))).first
        val kind = kinds.firstOrNull { it.verb == verbOf(line) } ?: return false
        // 数の欄の `$名前` (1.2.137) は数字の入力欄では打てないので、文字の編集で開く。
        if ((kind.verb in ActionDefinition.VARIABLE_VERBS || kind.verb == "add") &&
            ActionDefinition.VARIABLE_REFERENCE.containsMatchIn(line)) return false
        return kind.verb in listOf("set", "read-colors", "call", "command", "run-output", "type", "tap ui", "if", "repeat", "click", "long-click", "wait-ui", "wait-until", "wait-while", "touch", "swipe-path", "swipe-two-path", "drag") ||
            words.size == kind.fields.size + 1 || (kind.fields.lastOrNull() == R.string.action_edit_easing && words.size == kind.fields.size)
    }

    fun show(context: Context, initial: String, screen: ActionDefinition.Screen,
        apps: () -> List<AppCatalog.LaunchableApp>, draft: (String) -> Unit, apply: (String) -> Unit,
        cancel: () -> Unit, pick: (String) -> Unit, macros: () -> List<String> = { emptyList() }, pickElement: ((String) -> Unit)? = null): Dialog {
        // The same parts as the tab behind it: labelled fields, pill buttons and hint boxes (0.8.603).
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val fields = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val error = ActionUi.label(context, "", 11f, ActionUi.dangerColor)
        // 行末の `exact` (1.0.203) は欄ではなく下の切り替えで持つ。
        // 行末の `fling` (払い、1.1.56) も同じく下の切り替えで持つ (swipe と drag)。
        val trailing = ActionDefinition.splitTrailing(initial.trim().split(Regex("\\s+")))
        var exact = trailing.exact
        var fling = trailing.fling
        val trimmed = if (exact || fling) trailing.words.joinToString(" ") else initial.trim()
        val initialVerb = verbOf(trimmed)
        val available = if (initialVerb in listOf("repeat", "if", "try")) kinds.filter { it.verb == initialVerb }
            else kinds.filterNot { it.verb in listOf("repeat", "if", "try", "touch", "swipe-path", "swipe-two-path") && it.verb != initialVerb }
        var kind = available.firstOrNull { it.verb == initialVerb }
            ?: kinds.first { it.verb == "wait" }
        // repeat は「3」「forever」「until 条件」「5 until 条件」を 1 つの欄で受ける (1.0.188)。
        var values = if (kind.verb in listOf("command", "run-output", "type", "tap ui", "if", "repeat", "click", "long-click")) listOf(trimmed.removePrefix(kind.verb).trimStart())
            else if (kind.verb in listOf("wait-ui", "wait-until", "wait-while", "touch", "swipe-path", "swipe-two-path")) trimmed.split(Regex("\\s+"), limit = 3).drop(1)
            // drag は「単位・1 区間の時間・点の並び (空白区切り)」の 3 欄。点は 1 つの欄にまとめる。
            // call は「名前・値 (空白区切り、無くてもよい)」の 2 欄 (1.0.191)。
            else if (kind.verb == "set") trimmed.split(Regex("\\s+"), limit = 3).drop(1)
            // read-colors は「変数の名前・点の並び (空白区切り)」の 2 欄 (1.0.200)。
            else if (kind.verb == "read-colors") trimmed.split(Regex("\\s+"), limit = 3).drop(1).let { if (it.size == 1) it + "" else it }
            else if (kind.verb == "call") trimmed.split(Regex("\\s+"), limit = 3).drop(1).let { if (it.size == 1) it + "" else it }
            else if (kind.verb == "drag") trimmed.split(Regex("\\s+"), limit = 4).drop(1).let { if (it.size == 2) it + "" else it }
            else trimmed.split(Regex("\\s+")).drop(1)
        if (kind.fields.lastOrNull() == R.string.action_edit_easing && values.size == kind.fields.size - 1) values = values + "linear"
        if (values.size != kind.fields.size) values = kind.defaults
        var current = initial
        var rendering = false
        var revision = 0
        val picker = ActionUi.spinner(context, available.map { context.getString(it.label) }, available.indexOf(kind)).apply {
            contentDescription = context.getString(R.string.action_edit_type)
        }
        ActionUi.labeled(context, body, context.getString(R.string.action_edit_type), ActionUi.framed(context, picker))
        ActionUi.add(body, fields)
        ActionUi.add(body, error, gap = 8)
        lateinit var dialog: Dialog
        var appDialog: Dialog? = null
        fun publish() {
            if (rendering) return
            current = (kind.verb + " " + values.joinToString(" ")).trimEnd() +
                (if (fling && kind.verb in ActionDefinition.FLING_VERBS) " fling" else "") +
                if (exact && kind.verb in ActionDefinition.EXACT_VERBS) " exact" else ""
            draft(current); error.text = ""
        }
        fun render() {
            rendering = true
            val renderedRevision = ++revision
            fields.removeAllViews()
            kind.fields.forEachIndexed { index, label ->
                val choices = when (label) {
                    R.string.action_edit_easing -> ActionGesture.EASINGS
                    R.string.action_edit_unit -> listOf("px", "percent")
                    R.string.action_edit_key -> listOf("back", "home", "recents", "shade", "quicksettings", "screenshot", "split", "lock")
                    else -> emptyList()
                }
                if (label == R.string.action_edit_path_data) {
                    val points = runCatching { ActionGesture.parse(values[0], values[1].substringBefore('|')) }.getOrNull()
                    ActionUi.add(fields, ActionUi.note(context, if (points == null) context.getString(R.string.action_path_missing)
                        else context.getString(R.string.action_gesture_summary, points.last().ms,
                            ActionGesture.speed(ActionGesture.convert(points, values[0], "px", screen)).toInt())))
                    ActionUi.add(fields, ActionUi.note(context, context.getString(R.string.action_path_hint)), gap = 6)
                } else if (choices.isNotEmpty()) {
                    // Keep an invalid existing value visible until the user deliberately fixes it.
                    val options = if (values[index] in choices) choices else choices + values[index]
                    val labels = if (label == R.string.action_edit_easing) options.map {
                        when (it) {
                            "linear" -> context.getString(R.string.action_easing_linear)
                            "accelerate" -> context.getString(R.string.action_easing_accelerate)
                            "decelerate" -> context.getString(R.string.action_easing_decelerate)
                            else -> it
                        }
                    } else options
                    val spinner = ActionUi.spinner(context, labels, options.indexOf(values[index])).apply {
                        contentDescription = context.getString(label)
                        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                                if (revision != renderedRevision || values[index] == options[position]) return
                                if (label == R.string.action_edit_unit && kind.verb == "drag") {
                                    // 単位を変えたら点も換算する (同じ場所を指したまま)。
                                    val converted = runCatching {
                                        values[2].trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ") { token ->
                                            val (x, y) = token.split(',').map { it.toFloat() }
                                            ActionGesture.convert(listOf(ActionGesture.Point(x, y, 0)), values[0], options[position], screen)
                                                .first().let { "${it.x.round3()},${it.y.round3()}" }
                                        }
                                    }.getOrNull()
                                    if (converted != null) values = values.toMutableList().apply { this[2] = converted }
                                }
                                if (label == R.string.action_edit_unit && kind.verb in listOf("touch", "swipe-path", "swipe-two-path")) {
                                    val converted = runCatching {
                                        values[1].split('|').joinToString(" | ") {
                                            ActionGesture.encode(ActionGesture.convert(ActionGesture.parse(values[0], it, startsAtZero = false), values[0], options[position], screen))
                                        }
                                    }.getOrNull()
                                    if (converted != null) values = values.toMutableList().apply { this[1] = converted }
                                }
                                values = values.toMutableList().apply { this[index] = options[position] }; publish()
                                if (label == R.string.action_edit_unit && kind.verb in listOf("touch", "swipe-path", "swipe-two-path", "drag")) render()
                            }
                        }
                    }
                    ActionUi.labeled(context, fields, context.getString(label), ActionUi.framed(context, spinner))
                } else {
                    val input = ActionUi.field(context).apply {
                        contentDescription = context.getString(label)
                        inputType = if (label in listOf(R.string.action_edit_package, R.string.action_edit_command, R.string.action_edit_macro_name,
                            R.string.action_edit_type_text, R.string.action_edit_call_args,
                            R.string.action_edit_variable, R.string.action_edit_variable_value, R.string.action_edit_color_points,
                            R.string.action_ui_selector, R.string.action_block_count, R.string.action_block_condition, R.string.action_edit_points))
                            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        else InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                        filters = arrayOf(InputFilter.LengthFilter(ActionDefinition.MAX_BYTES))
                        setText(values[index])
                        doAfterTextChanged {
                            if (revision == renderedRevision) {
                                values = values.toMutableList().apply { this[index] = it.toString() }; publish()
                            }
                        }
                    }
                    ActionUi.labeled(context, fields, context.getString(label), input)
                    fun hint(text: Int) = ActionUi.add(fields, ActionUi.note(context, context.getString(text)), gap = 6)
                    fun below(view: View) = ActionUi.add(fields, view, gap = 6)
                    if (label == R.string.action_block_count) hint(R.string.action_block_count_hint)
                    if (label == R.string.action_edit_type_text) hint(R.string.action_edit_type_hint)
                    if (label == R.string.action_edit_call_args) hint(R.string.action_edit_call_args_hint)
                    if (label == R.string.action_edit_variable) hint(R.string.action_edit_variable_hint)
                    if (label == R.string.action_edit_color_points) hint(R.string.action_color_points_hint)
                    if (label == R.string.action_edit_points) {
                        hint(R.string.action_points_hint)
                        val count = values[index].trim().split(Regex("\\s+")).count { it.isNotEmpty() }
                        val step = values.getOrNull(1)?.toLongOrNull()
                        if (count >= 2 && step != null) ActionUi.add(fields, ActionUi.note(context,
                            context.getString(R.string.action_drag_summary, count, step * (count - 1))), gap = 6)
                    }
                    if (label == R.string.action_block_condition) hint(R.string.action_block_condition_hint)
                    if (label == R.string.action_ui_selector) {
                        hint(R.string.action_ui_hint)
                        if (pickElement != null) below(ActionUi.pill(context, context.getString(R.string.action_ui_pick)) {
                            try { pickElement(current); dialog.dismiss() }
                            catch (e: Exception) { error.text = e.message }
                        })
                    }
                    if (label == R.string.action_edit_macro_name) {
                        below(ActionUi.pill(context, context.getString(R.string.action_edit_pick_macro)) {
                            val names = macros()
                            val selectionDialog = ActionUi.choices(context, context.getString(R.string.action_edit_pick_macro), names) { position ->
                                input.setText(names[position])
                            }
                            appDialog = selectionDialog
                            selectionDialog.show()
                        })
                    }
                    if (label == R.string.action_edit_package) {
                        if (kind.verb == "target") {
                            hint(R.string.action_edit_current_hint)
                            below(ActionUi.pill(context, context.getString(R.string.action_edit_current)) {
                                input.setText(ActionDefinition.CURRENT_TARGET)
                            })
                        }
                        below(ActionUi.pill(context, context.getString(R.string.edge_pick_app)) {
                            val entries = apps()
                            val search = ActionUi.field(context).apply { hint = context.getString(R.string.edge_search_apps) }
                            val list = ListView(context).apply { divider = null }
                            val contents = LinearLayout(context).apply {
                                orientation = LinearLayout.VERTICAL
                                addView(search, LinearLayout.LayoutParams(-1, -2))
                                addView(list, LinearLayout.LayoutParams(-1, ActionUi.dp(context, 300)).apply {
                                    topMargin = ActionUi.dp(context, 8)
                                })
                            }
                            var visible = entries
                            val adapter = ActionUi.listAdapter(context, mutableListOf(), roomy = true)
                            fun filter() {
                                val query = search.text.toString()
                                visible = entries.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }
                                adapter.clear(); adapter.addAll(visible.map { it.label + "\n" + it.packageName })
                            }
                            list.adapter = adapter
                            search.doAfterTextChanged { filter() }; filter()
                            val selectionDialog = ActionUi.modal(context, context.getString(R.string.edge_pick_app),
                                content = contents, scroll = false)
                            list.setOnItemClickListener { _, _, position, _ -> input.setText(visible[position].packageName); selectionDialog.dismiss() }
                            appDialog = selectionDialog
                            selectionDialog.show()
                        })
                    }
                }
            }
            if (kind.verb in listOf("tap", "long-press", "swipe", "double-tap", "pinch-in", "pinch-out", "swipe-two", "swipe-path", "swipe-two-path", "drag")) {
                ActionUi.add(fields, ActionUi.pill(context, context.getString(R.string.action_edit_pick)) {
                    try { pick(current); dialog.dismiss() }
                    catch (e: Exception) { error.text = e.message }
                })
            }
            if (kind.verb in ActionDefinition.FLING_VERBS) ActionUi.add(fields,
                com.zerotoship.z2term.edge.EdgeSettingsUi.toggleRow(context, context.getString(R.string.action_edit_fling), fling) {
                    fling = it; publish()
                })
            if (kind.verb in ActionDefinition.EXACT_VERBS) ActionUi.add(fields,
                com.zerotoship.z2term.edge.EdgeSettingsUi.toggleRow(context, context.getString(R.string.action_edit_exact), exact) {
                    exact = it; publish()
                })
            if (R.string.action_edit_easing in kind.fields)
                ActionUi.add(fields, ActionUi.note(context, context.getString(R.string.action_easing_hint)), gap = 6)
            if (kind.verb in listOf("pinch-in", "pinch-out", "swipe-two"))
                ActionUi.add(fields, ActionUi.note(context, context.getString(R.string.action_two_pick_hint)), gap = 6)
            rendering = false
        }
        render()
        picker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (kind == available[position]) return
                kind = available[position]; values = kind.defaults; publish(); render()
            }
        }
        dialog = ActionUi.modal(context, context.getString(R.string.action_edit_step), content = body,
            confirm = context.getString(R.string.action_edit_apply)) {
            try {
                ActionEditorDocument.singleLine(current)
                // The entire document, including the real target/order, is checked on save.
                val executable = if (kind.verb in listOf("repeat", "if", "try")) current + "\nwait 0\nend" else current
                ActionDefinition.parse("version=2\nscreen=$screen\ntarget org.example.target\n$executable\nwait 0")
                apply(current); it.dismiss()
            } catch (e: Exception) { error.text = e.message }
        }
        // Cancel, Back and an outside tap all cancel the dialog, and all of them drop the draft.
        dialog.setOnCancelListener { cancel() }
        dialog.setOnDismissListener { appDialog?.dismiss() }
        dialog.show()
        return dialog
    }
}
