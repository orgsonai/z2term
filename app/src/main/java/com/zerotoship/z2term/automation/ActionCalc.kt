package com.zerotoship.z2term.automation

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * `calc 名前 = 式` (1.2.139) の式。`+` `-` `*` `/`・かっこ・符号・数 (`12`、`3.5`)・`$名前` だけを持つ。
 * かけ算と割り算を先に、同じ強さは左から計算する。条件の `var 名前>式` の右側 (1.2.140) も同じ式を使う。
 *
 * 計算は 10 進数のまま正確に行う ([BigDecimal])。2 進数の小数 (Double) だと 0.1 + 0.2 が 0.30000000000000004 になり、
 * 条件の `var x=0.3` が成り立たず、`type-var` で長い数が打たれる。割り算と最後の答えは小数第 [SCALE] 位で四捨五入する
 * (10 / 3 は 3.333333)。答えは末尾の 0 を落とした普通の書き方 (`3`、`2.5`、`-0.25`) にする。
 *
 * sin・cos・乱数・文字の加工などは入れない。四則演算より先はシェル (`run-output`) に任せる。
 */
internal object ActionCalc {
    /** 割り算と答えを丸める小数の桁数。 */
    const val SCALE = 6
    /** 途中の値も含めた大きさの上限 (かけ算を重ねて桁が際限なく増えないように)。 */
    private val LIMIT = BigDecimal("1e15")
    /** かっこと符号の入れ子の上限。 */
    private const val MAX_DEPTH = 32

    sealed interface Expr {
        data class Number(val value: BigDecimal) : Expr
        data class Variable(val name: String) : Expr
        data class Negate(val operand: Expr) : Expr
        data class Binary(val operator: Char, val left: Expr, val right: Expr) : Expr
    }

    private val token = Regex("\\s*(?:([0-9]+(?:\\.[0-9]+)?)|\\$([A-Za-z_][A-Za-z0-9_]{0,31})|([-+*/()]))")

    /** [text] を式として読む。形がおかしければ [IllegalArgumentException]。 */
    fun parse(text: String): Expr {
        val tokens = mutableListOf<String>()
        var at = 0
        while (at < text.length && text.substring(at).isNotBlank()) {
            val match = token.matchAt(text, at)
                ?: throw IllegalArgumentException("calc: unexpected '${text.substring(at).trim().take(10)}'")
            val (number, name, symbol) = match.destructured
            tokens += when { number.isNotEmpty() -> number; name.isNotEmpty() -> "$$name"; else -> symbol }
            at = match.range.last + 1
        }
        require(tokens.isNotEmpty()) { "calc: empty expression" }
        return Reader(tokens).run { expression(0).also { finish() } }
    }

    /** 再帰下降。式 = 項 (± 項)…、項 = 因子 (×÷ 因子)…、因子 = 符号 因子 | 数 | $名前 | ( 式 )。 */
    private class Reader(val tokens: List<String>) {
        var position = 0
        fun peek() = tokens.getOrNull(position)
        fun finish() = require(position == tokens.size) { "calc: unexpected '${tokens[position]}'" }
        fun expression(depth: Int): Expr {
            var left = term(depth)
            while (peek() == "+" || peek() == "-") {
                val operator = tokens[position++][0]
                left = Expr.Binary(operator, left, term(depth))
            }
            return left
        }
        fun term(depth: Int): Expr {
            var left = factor(depth)
            while (peek() == "*" || peek() == "/") {
                val operator = tokens[position++][0]
                left = Expr.Binary(operator, left, factor(depth))
            }
            return left
        }
        fun factor(depth: Int): Expr {
            require(depth <= MAX_DEPTH) { "calc: too deeply nested" }
            val t = peek() ?: throw IllegalArgumentException("calc: the expression ends too early")
            position++
            return when {
                t == "-" -> Expr.Negate(factor(depth + 1))
                t == "+" -> factor(depth + 1)
                t == "(" -> expression(depth + 1).also {
                    require(peek() == ")") { "calc: missing )" }
                    position++
                }
                t.startsWith('$') -> Expr.Variable(t.drop(1))
                t[0].isDigit() -> Expr.Number(BigDecimal(t))
                else -> throw IllegalArgumentException("calc: unexpected '$t'")
            }
        }
    }

    /**
     * [expr] を今の [variables] で計算した答え (文字)。入れていない変数・数でない値・0 で割る・大きすぎる値は失敗。
     */
    fun evaluate(expr: Expr, variables: Map<String, String>): String {
        fun checked(value: BigDecimal): BigDecimal {
            require(value.abs() < LIMIT) { "calc: the value is too large" }
            return value
        }
        fun value(e: Expr): BigDecimal = when (e) {
            is Expr.Number -> e.value
            is Expr.Variable -> BigDecimal(ActionDefinition.variableNumber(e.name, variables))
            is Expr.Negate -> value(e.operand).negate()
            is Expr.Binary -> {
                val a = value(e.left); val b = value(e.right)
                checked(when (e.operator) {
                    '+' -> a + b
                    '-' -> a - b
                    '*' -> a * b
                    else -> {
                        require(b.signum() != 0) { "calc: division by zero" }
                        a.divide(b, SCALE, RoundingMode.HALF_UP)
                    }
                })
            }
        }
        val result = checked(value(expr)).setScale(SCALE, RoundingMode.HALF_UP).stripTrailingZeros()
        return if (result.signum() == 0) "0" else result.toPlainString()
    }

    /** [expr] の中の変数の名前。 */
    fun variables(expr: Expr): Set<String> = when (expr) {
        is Expr.Number -> emptySet()
        is Expr.Variable -> setOf(expr.name)
        is Expr.Negate -> variables(expr.operand)
        is Expr.Binary -> variables(expr.left) + variables(expr.right)
    }
}
