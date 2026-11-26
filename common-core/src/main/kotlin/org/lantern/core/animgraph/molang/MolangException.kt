package org.lantern.core.animgraph.molang

/**
 * molang 编译错误。[position] 是源码里的字符下标（0 起），报错信息里换算成 1 起的列号，
 * 并附上出错位置前后的片段，作者不用自己去数第几个字符
 */
class MolangException(
    val reason: String,
    val source: String,
    val position: Int
) : RuntimeException() {

    override val message: String
        get() = "$reason（第 ${position + 1} 个字符）：${excerpt()}"

    private fun excerpt(): String {
        if (source.isEmpty()) return "<空表达式>"
        val at = position.coerceIn(0, source.length)
        val start = (at - 20).coerceAtLeast(0)
        val end = (at + 20).coerceAtMost(source.length)
        val head = (if (start > 0) "…" else "") + source.substring(start, at)
        val tail = source.substring(at, end) + (if (end < source.length) "…" else "")
        return "$head▶$tail"
    }
}
