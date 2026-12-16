package org.lantern.core.image

/**
 * 世界图片文字里的实体变量记号 `%键%`：取值来自图片所绑定实体的变量表（opcode 31）。
 *
 * 键不含空白与 `%`。取不到值的记号原样保留（同 uix 的 PlaceholderStore），所以
 * "暴击 50% 到 80%" 这类正文不会被吞掉，配置漏设变量时也能一眼看出来。
 * 服务端用 [tokens] 找出挂载时要按 PlaceholderAPI 预填的键，客户端每帧用 [substitute] 出最终文字。
 */
object ImageVars {

    /** 文字里出现的全部键（去重、按出现顺序） */
    fun tokens(text: String): List<String> {
        if (text.indexOf('%') < 0) return emptyList()
        val keys = LinkedHashSet<String>()
        scan(text) { key -> keys.add(key); null }
        return keys.toList()
    }

    /** 把能取到值的 `%键%` 换成值；没有记号时原样返回同一个字符串 */
    fun substitute(text: String, lookup: (String) -> String?): String {
        if (text.indexOf('%') < 0) return text
        return scan(text, lookup)
    }

    private inline fun scan(text: String, lookup: (String) -> String?): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val start = text.indexOf('%', i)
            if (start < 0) {
                out.append(text, i, text.length)
                break
            }
            out.append(text, i, start)
            val end = text.indexOf('%', start + 1)
            if (end < 0) {
                out.append(text, start, text.length)
                break
            }
            if (!isKey(text, start + 1, end)) {
                // 不是记号：只吐出这个 %，从下一个字符接着找（它后面的 % 可能是一个记号的开头）
                out.append('%')
                i = start + 1
                continue
            }
            val value = lookup(text.substring(start + 1, end))
            if (value != null) out.append(value) else out.append(text, start, end + 1)
            i = end + 1
        }
        return out.toString()
    }

    private fun isKey(text: String, from: Int, to: Int): Boolean {
        if (from >= to) return false
        for (index in from until to) {
            if (Character.isWhitespace(text[index])) return false
        }
        return true
    }
}
