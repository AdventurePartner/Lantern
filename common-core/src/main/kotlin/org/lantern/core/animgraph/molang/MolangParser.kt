package org.lantern.core.animgraph.molang

/** 语法树。[pos] 指向该节点在源码里的起点，编译期报错用 */
internal sealed class Node(val pos: Int)

internal class NumLit(pos: Int, val value: Double) : Node(pos)
internal class StrLit(pos: Int, val value: String) : Node(pos)

/** `q.foo` / `v.bar` / `t.x` / `c.y` / `math.pi`；namespace 已归一成全名 */
internal class PathRef(pos: Int, val namespace: String, val name: String) : Node(pos)
internal class Call(pos: Int, val namespace: String, val name: String, val args: List<Node>) : Node(pos)
internal class Unary(pos: Int, val op: String, val operand: Node) : Node(pos)
internal class Binary(pos: Int, val op: String, val left: Node, val right: Node) : Node(pos)

/** `a ? b : c`；没有 `:` 分支的二元条件 `a ? b` 在条件为假时得 0 */
internal class Conditional(pos: Int, val cond: Node, val then: Node, val otherwise: Node?) : Node(pos)
internal class Assign(pos: Int, val target: PathRef, val value: Node) : Node(pos)
internal class Return(pos: Int, val value: Node) : Node(pos)

/** 复合表达式（含 `;` 或花括号块）：按序执行，值取第一条执行到的 return，没有 return 得 0 */
internal class Block(pos: Int, val statements: List<Node>) : Node(pos)

/**
 * Pratt 解析器。优先级（低到高）：
 * 赋值 `=` < 条件 `?:` < `??` < `||` < `&&` < `== !=` < `< <= > >=` < `+ -` < `* /` < 一元 `! - +`
 */
internal class MolangParser(private val src: String) {

    private val tokens = MolangLexer(src).tokenize()
    private var p = 0

    private val peek: Token get() = tokens[p]

    private fun next(): Token = tokens[p++]

    private fun fail(reason: String, at: Token = peek): Nothing = throw MolangException(reason, src, at.pos)

    private fun expectOp(op: String) {
        if (!peek.isOp(op)) fail("此处应为 '$op'，实际是 $peek")
        p++
    }

    fun parseProgram(): Node {
        if (peek.type == TokenType.EOF) fail("表达式为空")
        val statements = ArrayList<Node>()
        var complex = false
        while (peek.type != TokenType.EOF) {
            if (peek.isOp(";")) {
                complex = true
                p++
                continue
            }
            statements += parseStatement()
            when {
                peek.isOp(";") -> {
                    complex = true
                    p++
                }
                peek.type != TokenType.EOF -> fail("多余的内容 $peek，语句之间要用 ';' 分隔")
            }
        }
        if (!complex && statements.size == 1 && statements[0] !is Return) return statements[0]
        return Block(0, statements)
    }

    private fun parseStatement(): Node {
        val t = peek
        if (t.type == TokenType.IDENT && t.text == "return") {
            p++
            return Return(t.pos, parseExpression())
        }
        if (t.type == TokenType.IDENT && (t.text == "loop" || t.text == "for_each" || t.text == "break" || t.text == "continue")) {
            fail("不支持 ${t.text}（Lantern 的 molang 不含循环）", t)
        }
        return parseExpression()
    }

    private fun parseExpression(): Node = parseAssignment()

    private fun parseAssignment(): Node {
        val left = parseConditional()
        if (peek.isOp("=")) {
            val eq = next()
            if (left !is PathRef || (left.namespace != "variable" && left.namespace != "temp")) {
                fail("只能给 v.* 或 t.* 赋值", eq)
            }
            return Assign(left.pos, left, parseAssignment())
        }
        return left
    }

    private fun parseConditional(): Node {
        val cond = parseCoalesce()
        if (peek.isOp("?")) {
            p++
            val then = parseAssignment()
            if (peek.isOp(":")) {
                p++
                val otherwise = parseAssignment()
                return Conditional(cond.pos, cond, then, otherwise)
            }
            return Conditional(cond.pos, cond, then, null)
        }
        return cond
    }

    private fun parseCoalesce(): Node {
        var left = parseOr()
        while (peek.isOp("??")) {
            p++
            left = Binary(left.pos, "??", left, parseOr())
        }
        return left
    }

    private fun parseOr(): Node {
        var left = parseAnd()
        while (peek.isOp("||")) {
            p++
            left = Binary(left.pos, "||", left, parseAnd())
        }
        return left
    }

    private fun parseAnd(): Node {
        var left = parseEquality()
        while (peek.isOp("&&")) {
            p++
            left = Binary(left.pos, "&&", left, parseEquality())
        }
        return left
    }

    private fun parseEquality(): Node {
        var left = parseRelational()
        while (peek.isOp("==") || peek.isOp("!=")) {
            val op = next().text
            left = Binary(left.pos, op, left, parseRelational())
        }
        return left
    }

    private fun parseRelational(): Node {
        var left = parseAdditive()
        while (peek.isOp("<") || peek.isOp("<=") || peek.isOp(">") || peek.isOp(">=")) {
            val op = next().text
            left = Binary(left.pos, op, left, parseAdditive())
        }
        return left
    }

    private fun parseAdditive(): Node {
        var left = parseMultiplicative()
        while (peek.isOp("+") || peek.isOp("-")) {
            val op = next().text
            left = Binary(left.pos, op, left, parseMultiplicative())
        }
        return left
    }

    private fun parseMultiplicative(): Node {
        var left = parseUnary()
        while (peek.isOp("*") || peek.isOp("/")) {
            val op = next().text
            left = Binary(left.pos, op, left, parseUnary())
        }
        return left
    }

    private fun parseUnary(): Node {
        val t = peek
        if (t.isOp("!") || t.isOp("-") || t.isOp("+")) {
            p++
            return Unary(t.pos, t.text, parseUnary())
        }
        return parsePrimary()
    }

    private fun parsePrimary(): Node {
        val t = next()
        return when (t.type) {
            TokenType.NUMBER -> NumLit(t.pos, t.number)
            TokenType.STRING -> StrLit(t.pos, t.text)
            TokenType.IDENT -> parsePath(t)
            TokenType.OP -> when (t.text) {
                "(" -> {
                    val inner = parseExpression()
                    expectOp(")")
                    inner
                }
                "{" -> parseBlock(t)
                else -> fail("此处不能出现 $t", t)
            }
            TokenType.EOF -> fail("表达式不完整", t)
        }
    }

    private fun parseBlock(open: Token): Node {
        val statements = ArrayList<Node>()
        while (!peek.isOp("}")) {
            if (peek.type == TokenType.EOF) fail("花括号没有闭合", open)
            if (peek.isOp(";")) {
                p++
                continue
            }
            statements += parseStatement()
            if (!peek.isOp(";") && !peek.isOp("}")) fail("块内语句之间要用 ';' 分隔")
        }
        p++
        return Block(open.pos, statements)
    }

    private fun parsePath(first: Token): Node {
        when (first.text) {
            "true" -> return NumLit(first.pos, 1.0)
            "false" -> return NumLit(first.pos, 0.0)
            "this" -> fail("不支持 this", first)
        }
        val namespace = when (first.text) {
            "query", "q" -> "query"
            "variable", "v" -> "variable"
            "temp", "t" -> "temp"
            "context", "c" -> "context"
            "math" -> "math"
            "geometry", "material", "texture", "array" -> fail("不支持 ${first.text}.*", first)
            else -> fail("未知的名字 '${first.text}'，应以 q. / v. / t. / math. 开头", first)
        }
        if (!peek.isOp(".")) fail("'${first.text}' 后面应接 '.名字'")
        p++
        val nameToken = next()
        if (nameToken.type != TokenType.IDENT) fail("'${first.text}.' 后面应是名字", nameToken)
        var name = nameToken.text
        // 变量允许 `v.a.b` 这种带点的结构体写法，整体当一个名字
        while (peek.isOp(".") && (namespace == "variable" || namespace == "temp")) {
            p++
            val part = next()
            if (part.type != TokenType.IDENT) fail("'.' 后面应是名字", part)
            name += "." + part.text
        }
        if (peek.isOp("(")) {
            p++
            val args = ArrayList<Node>()
            if (!peek.isOp(")")) {
                while (true) {
                    args += parseExpression()
                    if (peek.isOp(",")) {
                        p++
                        continue
                    }
                    break
                }
            }
            expectOp(")")
            return Call(first.pos, namespace, name, args)
        }
        return PathRef(first.pos, namespace, name)
    }
}
