package org.lantern.core.animgraph.molang

internal enum class TokenType { NUMBER, STRING, IDENT, OP, EOF }

internal class Token(val type: TokenType, val text: String, val number: Double, val pos: Int) {
    fun isOp(op: String) = type == TokenType.OP && text == op
    override fun toString(): String = if (type == TokenType.EOF) "<结尾>" else "'$text'"
}

/**
 * 词法分析。molang 不区分大小写，标识符一律转小写；字符串字面量保持原样
 * （物品名、lore 这类比较要按原文匹配）
 */
internal class MolangLexer(private val src: String) {

    private companion object {
        /** 按长度降序：先匹配双字符运算符，免得 `==` 被拆成两个 `=` */
        val OPERATORS = listOf(
            "??", "==", "!=", "<=", ">=", "&&", "||", "->",
            "+", "-", "*", "/", "(", ")", ",", ";", "?", ":", "<", ">", "!", "=", "{", "}", "[", "]", "."
        )
    }

    private var i = 0

    fun tokenize(): List<Token> {
        val out = ArrayList<Token>()
        while (true) {
            skipWhitespace()
            if (i >= src.length) {
                out += Token(TokenType.EOF, "", 0.0, src.length)
                return out
            }
            val c = src[i]
            val prev = out.lastOrNull()
            // `.5` 是数字，`q.foo` 里的点是成员访问：点后跟数字且前面不是标识符/右括号才当数字
            val leadingDotNumber = c == '.' && i + 1 < src.length && src[i + 1].isDigit() &&
                (prev == null || (prev.type != TokenType.IDENT && !prev.isOp(")")))
            when {
                c.isDigit() || leadingDotNumber -> out += readNumber()
                c == '\'' -> out += readString()
                c.isLetter() || c == '_' -> out += readIdent()
                else -> out += readOperator()
            }
        }
    }

    private fun skipWhitespace() {
        while (i < src.length && src[i].isWhitespace()) i++
    }

    private fun readNumber(): Token {
        val start = i
        while (i < src.length && src[i].isDigit()) i++
        if (i < src.length && src[i] == '.' && i + 1 < src.length && src[i + 1].isDigit()) {
            i++
            while (i < src.length && src[i].isDigit()) i++
        } else if (i < src.length && src[i] == '.' && (i + 1 >= src.length || !src[i + 1].isLetter())) {
            // `1.` 这种末尾带点的写法 Blockbench 偶尔会导出
            i++
        }
        if (i < src.length && (src[i] == 'e' || src[i] == 'E')) {
            val save = i
            i++
            if (i < src.length && (src[i] == '+' || src[i] == '-')) i++
            if (i < src.length && src[i].isDigit()) {
                while (i < src.length && src[i].isDigit()) i++
            } else {
                i = save
            }
        }
        val text = src.substring(start, i)
        // 基岩版资产里常见 `1.5f` 这种 C 风格后缀，吞掉即可
        if (i < src.length && (src[i] == 'f' || src[i] == 'F') &&
            (i + 1 >= src.length || !src[i + 1].isLetterOrDigit())
        ) i++
        val value = text.toDoubleOrNull() ?: throw MolangException("无法识别的数字 '$text'", src, start)
        return Token(TokenType.NUMBER, text, value, start)
    }

    private fun readString(): Token {
        val start = i
        i++
        val sb = StringBuilder()
        while (i < src.length && src[i] != '\'') {
            sb.append(src[i])
            i++
        }
        if (i >= src.length) throw MolangException("字符串缺少结尾的单引号", src, start)
        i++
        return Token(TokenType.STRING, sb.toString(), 0.0, start)
    }

    private fun readIdent(): Token {
        val start = i
        while (i < src.length && (src[i].isLetterOrDigit() || src[i] == '_')) i++
        return Token(TokenType.IDENT, src.substring(start, i).lowercase(), 0.0, start)
    }

    private fun readOperator(): Token {
        for (op in OPERATORS) {
            if (src.startsWith(op, i)) {
                val token = Token(TokenType.OP, op, 0.0, i)
                i += op.length
                return token
            }
        }
        throw MolangException("无法识别的字符 '${src[i]}'", src, i)
    }
}
