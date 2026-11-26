package org.lantern.core.animgraph.molang

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * `math.*` 函数表，语义对齐基岩版：三角函数收发都是角度；
 * random 系列用环境里的随机源（同一实体内可复现）
 */
internal object MolangMath {

    class Fn(val name: String, val minArgs: Int, val maxArgs: Int, val pure: Boolean, val impl: (DoubleArray, MolangEnv?) -> Double)

    private val table = LinkedHashMap<String, Fn>()

    private fun pure(name: String, args: Int, impl: (DoubleArray) -> Double) {
        table[name] = Fn(name, args, args, true) { a, _ -> impl(a) }
    }

    private fun random(name: String, args: Int, impl: (DoubleArray, MolangEnv) -> Double) {
        table[name] = Fn(name, args, args, false) { a, env -> impl(a, env ?: error("random 需要求值环境")) }
    }

    private const val DEG = PI / 180.0

    private fun ease(name: String, f: (Double) -> Double) {
        // 基岩版缓动函数签名：math.ease_xxx(start, end, 0_to_1)
        pure(name, 3) { a -> a[0] + (a[1] - a[0]) * f(a[2].coerceIn(0.0, 1.0)) }
    }

    private fun easeSet(base: String, easeIn: (Double) -> Double) {
        val easeOut: (Double) -> Double = { t -> 1 - easeIn(1 - t) }
        val inOut: (Double) -> Double = { t -> if (t < 0.5) easeIn(t * 2) / 2 else 1 - easeIn((1 - t) * 2) / 2 }
        ease("ease_in_$base", easeIn)
        ease("ease_out_$base", easeOut)
        ease("ease_in_out_$base", inOut)
    }

    init {
        pure("abs", 1) { abs(it[0]) }
        pure("acos", 1) { Math.acos(it[0]) / DEG }
        pure("asin", 1) { Math.asin(it[0]) / DEG }
        pure("atan", 1) { Math.atan(it[0]) / DEG }
        pure("atan2", 2) { Math.atan2(it[0], it[1]) / DEG }
        pure("ceil", 1) { Math.ceil(it[0]) }
        pure("clamp", 3) { it[0].coerceIn(minOf(it[1], it[2]), maxOf(it[1], it[2])) }
        pure("copy_sign", 2) { Math.copySign(it[0], it[1]) }
        pure("cos", 1) { Math.cos(it[0] * DEG) }
        pure("exp", 1) { Math.exp(it[0]) }
        pure("floor", 1) { floor(it[0]) }
        pure("hermite_blend", 1) { val t = it[0]; 3 * t * t - 2 * t * t * t }
        pure("inverse_lerp", 3) { if (it[1] == it[0]) 0.0 else (it[2] - it[0]) / (it[1] - it[0]) }
        pure("lerp", 3) { it[0] + (it[1] - it[0]) * it[2] }
        pure("lerprotate", 3) { it[0] + minAngle(it[1] - it[0]) * it[2] }
        pure("ln", 1) { Math.log(it[0]) }
        pure("max", 2) { maxOf(it[0], it[1]) }
        pure("min", 2) { minOf(it[0], it[1]) }
        pure("min_angle", 1) { minAngle(it[0]) }
        pure("mod", 2) { if (it[1] == 0.0) 0.0 else it[0] % it[1] }
        pure("pow", 2) { it[0].pow(it[1]) }
        pure("round", 1) { Math.round(it[0]).toDouble() }
        pure("sign", 1) { if (it[0] >= 0) 1.0 else -1.0 }
        pure("sin", 1) { Math.sin(it[0] * DEG) }
        pure("sqrt", 1) { sqrt(it[0]) }
        pure("trunc", 1) { if (it[0] < 0) Math.ceil(it[0]) else floor(it[0]) }
        table["pi"] = Fn("pi", 0, 0, true) { _, _ -> PI }

        random("random", 2) { a, env -> a[0] + env.random.nextDouble() * (a[1] - a[0]) }
        random("random_integer", 2) { a, env ->
            val lo = Math.round(a[0])
            val hi = Math.round(a[1])
            if (hi <= lo) lo.toDouble() else (lo + (env.random.nextDouble() * (hi - lo + 1)).toLong()).toDouble()
        }
        random("die_roll", 3) { a, env ->
            var sum = 0.0
            repeat(a[0].toInt().coerceAtLeast(0)) { sum += a[1] + env.random.nextDouble() * (a[2] - a[1]) }
            sum
        }
        random("die_roll_integer", 3) { a, env ->
            var sum = 0.0
            val lo = Math.round(a[1])
            val hi = Math.round(a[2])
            repeat(a[0].toInt().coerceAtLeast(0)) {
                sum += if (hi <= lo) lo.toDouble() else (lo + (env.random.nextDouble() * (hi - lo + 1)).toLong()).toDouble()
            }
            sum
        }

        easeSet("quad") { t -> t * t }
        easeSet("cubic") { t -> t * t * t }
        easeSet("quart") { t -> t * t * t * t }
        easeSet("quint") { t -> t * t * t * t * t }
        easeSet("sine") { t -> 1 - Math.cos(t * PI / 2) }
        easeSet("expo") { t -> if (t == 0.0) 0.0 else 2.0.pow(10 * t - 10) }
        easeSet("circ") { t -> 1 - sqrt(1 - t * t) }
        easeSet("back") { t -> 2.70158 * t * t * t - 1.70158 * t * t }
    }

    fun minAngle(value: Double): Double {
        var v = value % 360.0
        if (v >= 180.0) v -= 360.0
        if (v < -180.0) v += 360.0
        return v
    }

    fun lookup(name: String): Fn? = table[name]

    fun names(): Set<String> = table.keys
}
