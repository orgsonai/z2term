package com.zerotoship.z2term.automation

import com.zerotoship.z2term.automation.ActionDefinition.Step

/**
 * `z2-ui run` (1.2.69・利用者の要望) で AI が画面操作のマクロを動かす前に、マクロの中身を調べる。
 *
 * マクロは z2-action の実行の仕組みで動くので、1 手ごとの許可・承認・取り消せない操作の確認 ([UiBridge]) を通らない。
 * そこで動かす前に、呼び先も含めた全部の手順を見て:
 *  - 触るアプリ ([Plan.packages]、`launch` と手順の対象) と、今の前面を使うか ([Plan.current])
 *  - 取り消せない名前のボタンを押す手順 ([Plan.irreversible]、`click` / `long-click` / `tap ui` の選択子)
 *  - 名前で確かめられない押し方 ([Plan.unverifiable]、座標の tap / long-press / double-tap、フォーカスのある欄の
 *    enter、その場で手順を作る run-output)
 * を集める。判断 (断る・聞く) は [UiBridge] がする。ここは Android に触らない (JVM のテストで固定する)。
 */
internal object UiBridgeMacro {
    data class Plan(val packages: Set<String>, val current: Boolean, val irreversible: List<String>, val unverifiable: List<String>)

    fun plan(program: ActionProgram): Plan {
        val packages = linkedSetOf<String>()
        var current = false
        val irreversible = mutableListOf<String>()
        val unverifiable = mutableListOf<String>()
        fun target(name: String) { if (name == ActionDefinition.CURRENT_TARGET) current = true else packages += name }
        fun walk(steps: List<Step>) {
            for (step in steps) when (step) {
                is Step.Repeat -> { target(step.target); walk(step.body) }
                is Step.Try -> { walk(step.body); walk(step.recover) }
                is Step.Branch -> { target(step.target); walk(step.yes); walk(step.no) }
                is Step.Launch -> packages += step.packageName
                is Step.Ui -> {
                    target(step.target)
                    if (step.operation in setOf("click", "long-click") && risky(step.selector)) irreversible += "${step.operation} ${step.selector}"
                }
                is Step.UiTap -> { target(step.target); if (risky(step.selector)) irreversible += "tap ui ${step.selector}" }
                is Step.Input -> { target(step.target); if (step.text == null) unverifiable += "enter" }
                is Step.Stroke -> {
                    target(step.target)
                    // 始点と終点が同じ 1 本指 (tap / long-press / double-tap) は「押す」。なぞる・はらうは押さない。
                    if (step.x1 == step.x2 && step.y1 == step.y2 && step.path.isEmpty() && step.secondPath.isEmpty())
                        unverifiable += "press ${step.unit} ${step.x1} ${step.y1}"
                }
                is Step.Scroll -> target(step.target)
                is Step.WaitFor -> target(step.target)
                is Step.Watch -> target(step.target)
                is Step.ReadColors -> target(step.target)
                is Step.RunOutput -> { target(step.target); unverifiable += "run-output" }
                // 位置を変数で決める行 (1.2.137)。押す手順なら、どこを押すかは動かすまで分からない。
                is Step.Deferred -> if (step.verb != "wait") {
                    target(step.target)
                    if (step.verb in setOf("tap", "long-press", "double-tap")) unverifiable += step.line
                }
                else -> Unit
            }
        }
        program.definitions.values.forEach { walk(it.steps) }
        return Plan(packages, current, irreversible.distinct(), unverifiable.distinct())
    }

    /** 名前の分からない確認のボタン (OK・はい) も、マクロでは前の画面が読めないので当てる側に倒す。 */
    private fun risky(selector: ActionSelector) =
        UiBridgePolicy.irreversible(selector.toString(), selector.value) || UiBridgePolicy.confirmLike(selector.value)
}
