package org.lantern.core.animgraph.molang

import com.google.gson.JsonElement

/**
 * 编译选项。
 *
 * @param strict 查不到的 query / 函数直接报错。图与动作配置用严格模式（写错就该在加载时暴露），
 *   剪辑关键帧用宽松模式（第三方资产常引用 Lantern 没有的基岩版 query，编成 0 并记警告）
 * @param variables 已声明变量的类型查询；返回 null 视为未声明。为 null 时不检查声明
 * @param allowAssign 是否允许给 `v.*` 赋值（状态进出事件可以，转移条件不行）
 * @param warnings 宽松模式下的警告收集
 */
class MolangOptions(
    val strict: Boolean = false,
    val variables: ((String) -> MolangType?)? = null,
    val allowAssign: Boolean = true,
    val warnings: MutableList<String>? = null
) {
    companion object {
        @JvmField val LENIENT = MolangOptions()
    }
}

/** molang 编译入口。编译结果可被任意多个实体共享，求值只依赖传入的 [MolangEnv] */
object Molang {

    @JvmStatic
    @JvmOverloads
    fun compile(source: String, options: MolangOptions = MolangOptions.LENIENT): MolangExpr {
        val trimmed = source.trim()
        trimmed.toDoubleOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() }?.let { return ConstExpr(it) }
        val ast = MolangParser(trimmed).parseProgram()
        return MolangCompiler(trimmed, options).compileRoot(ast)
    }

    /** 关键帧/配置里的值：数字、布尔、或表达式字符串 */
    @JvmStatic
    @JvmOverloads
    fun compile(element: JsonElement, options: MolangOptions = MolangOptions.LENIENT): MolangExpr {
        if (element.isJsonPrimitive) {
            val p = element.asJsonPrimitive
            return when {
                p.isNumber -> ConstExpr(p.asDouble)
                p.isBoolean -> if (p.asBoolean) ConstExpr.ONE else ConstExpr.ZERO
                else -> compile(p.asString, options)
            }
        }
        throw MolangException("期望数字或表达式字符串", element.toString(), 0)
    }

    /** 只做语法与名字检查，返回错误信息（null = 通过）。服务端加载配置时用 */
    @JvmStatic
    fun check(source: String, options: MolangOptions): String? = try {
        compile(source, options)
        null
    } catch (e: MolangException) {
        e.message
    }

    @JvmStatic
    fun constant(value: Double): MolangExpr = ConstExpr(value)
}

/** 语法树 -> 闭包树。顺带做类型检查与常量折叠 */
internal class MolangCompiler(private val src: String, private val options: MolangOptions) {

    private class Typed(val expr: MolangExpr, val type: MolangType?)

    private var usesTemps = false
    private var usesReturn = false

    private fun fail(reason: String, node: Node): Nothing = throw MolangException(reason, src, node.pos)

    fun compileRoot(node: Node): MolangExpr {
        val body = compile(node).expr
        if (body.isConstant || (!usesTemps && !usesReturn)) return body
        val clearTemps = usesTemps
        return object : MolangExpr() {
            override fun eval(env: MolangEnv): Double {
                // t.* 只在一次求值内有效：每次从头求值前清掉，免得读到上一个实体留下的值
                if (clearTemps) java.util.Arrays.fill(env.temps, 0.0)
                env.returning = false
                val v = body.eval(env)
                if (env.returning) {
                    env.returning = false
                    return env.returnValue
                }
                return v
            }
        }
    }

    private fun compile(node: Node): Typed = when (node) {
        is NumLit -> Typed(ConstExpr(node.value), MolangType.NUMBER)
        is StrLit -> Typed(ConstExpr(MolangStrings.intern(node.value)), MolangType.STRING)
        is PathRef -> compilePath(node)
        is Call -> compileCall(node)
        is Unary -> compileUnary(node)
        is Binary -> compileBinary(node)
        is Conditional -> compileConditional(node)
        is Assign -> compileAssign(node)
        is Return -> {
            usesReturn = true
            val value = compile(node.value)
            val inner = value.expr
            Typed(object : MolangExpr() {
                override fun eval(env: MolangEnv): Double {
                    val v = inner.eval(env)
                    env.returning = true
                    env.returnValue = v
                    return v
                }
            }, value.type)
        }
        is Block -> compileBlock(node)
    }

    private fun compileBlock(node: Block): Typed {
        val statements = node.statements.map { compile(it).expr }.toTypedArray()
        return Typed(object : MolangExpr() {
            override fun eval(env: MolangEnv): Double {
                for (s in statements) {
                    s.eval(env)
                    // 块嵌在条件里时 return 要一路冒泡到最外层，由 compileRoot 的包装收尾
                    if (env.returning) return env.returnValue
                }
                return 0.0
            }
        }, MolangType.NUMBER)
    }

    private fun compilePath(node: PathRef): Typed = when (node.namespace) {
        "query" -> {
            val q = MolangQueries.value(node.name)
            if (q == null) {
                if (MolangQueries.function(node.name) != null) fail("q.${node.name} 需要参数，写成 q.${node.name}(...)", node)
                unknown("q.${node.name}", node)
            } else {
                val id = q.id
                Typed(object : MolangExpr() {
                    override fun eval(env: MolangEnv): Double = env.queries[id]
                }, q.type)
            }
        }
        "variable" -> {
            val type = declaredVariable(node)
            val id = MolangSymbolTable.VARIABLES.id(node.name)
            Typed(object : MolangExpr() {
                override fun eval(env: MolangEnv): Double = env.variables[id]
            }, type)
        }
        "temp" -> {
            usesTemps = true
            val id = MolangSymbolTable.TEMPS.id(node.name)
            Typed(object : MolangExpr() {
                override fun eval(env: MolangEnv): Double = env.temp(id)
            }, null)
        }
        "math" -> {
            val fn = MolangMath.lookup(node.name) ?: fail("未知的 math.${node.name}", node)
            if (fn.minArgs > 0) fail("math.${node.name} 需要参数", node)
            Typed(ConstExpr(fn.impl(DoubleArray(0), null)), MolangType.NUMBER)
        }
        else -> fail("不支持 ${node.namespace}.*", node)
    }

    private fun declaredVariable(node: PathRef): MolangType? {
        val lookup = options.variables ?: return null
        return lookup(node.name) ?: fail("未声明的参数 v.${node.name}（先在图的 params 或 params.yml 里声明）", node)
    }

    private fun unknown(what: String, node: Node): Typed {
        if (options.strict) fail("未知的 $what", node)
        options.warnings?.add("未知的 $what，按 0 处理：$src")
        return Typed(ConstExpr.ZERO, MolangType.NUMBER)
    }

    private fun compileCall(node: Call): Typed {
        val args = node.args.map { compile(it) }
        return when (node.namespace) {
            "math" -> {
                val fn = MolangMath.lookup(node.name) ?: return unknown("math.${node.name}", node)
                if (args.size < fn.minArgs || args.size > fn.maxArgs) {
                    fail("math.${node.name} 需要 ${fn.minArgs} 个参数，实际 ${args.size} 个", node)
                }
                args.forEachIndexed { i, a -> requireNumber(a, node.args[i], "math.${node.name} 的参数") }
                val exprs = args.map { it.expr }.toTypedArray()
                if (fn.pure && exprs.all { it.isConstant }) {
                    val values = DoubleArray(exprs.size) { exprs[it].eval(CONST_ENV) }
                    return Typed(ConstExpr(fn.impl(values, null)), MolangType.NUMBER)
                }
                val scratch = DoubleArray(exprs.size)
                val impl = fn.impl
                Typed(object : MolangExpr() {
                    override fun eval(env: MolangEnv): Double {
                        for (i in exprs.indices) scratch[i] = exprs[i].eval(env)
                        return impl(scratch, env)
                    }
                }, MolangType.NUMBER)
            }
            "query" -> {
                val fn = MolangQueries.function(node.name)
                if (fn == null) {
                    if (MolangQueries.value(node.name) != null) fail("q.${node.name} 不带参数", node)
                    return unknown("q.${node.name}(...)", node)
                }
                if (args.size != fn.params.size) {
                    fail("q.${node.name} 需要 ${fn.params.size} 个参数，实际 ${args.size} 个", node)
                }
                args.forEachIndexed { i, a ->
                    if (a.type != null && a.type != fn.params[i]) {
                        fail("q.${node.name} 的第 ${i + 1} 个参数应为${typeName(fn.params[i])}", node.args[i])
                    }
                }
                val exprs = args.map { it.expr }.toTypedArray()
                val scratch = DoubleArray(exprs.size)
                Typed(object : MolangExpr() {
                    override fun eval(env: MolangEnv): Double {
                        for (i in exprs.indices) scratch[i] = exprs[i].eval(env)
                        return env.functions.call(fn, scratch)
                    }
                }, fn.returns)
            }
            else -> fail("${node.namespace}.${node.name} 不能当函数调用", node)
        }
    }

    private fun compileUnary(node: Unary): Typed {
        val operand = compile(node.operand)
        requireNumber(operand, node.operand, "一元 '${node.op}'")
        val inner = operand.expr
        val expr: MolangExpr = when (node.op) {
            "!" -> object : MolangExpr() {
                override fun eval(env: MolangEnv): Double = if (inner.eval(env) == 0.0) 1.0 else 0.0
            }
            "-" -> object : MolangExpr() {
                override fun eval(env: MolangEnv): Double = -inner.eval(env)
            }
            else -> inner
        }
        return Typed(fold(expr, inner), MolangType.NUMBER)
    }

    private fun compileBinary(node: Binary): Typed {
        val l = compile(node.left)
        val r = compile(node.right)
        val a = l.expr
        val b = r.expr
        val op = node.op
        when (op) {
            "==", "!=" -> if (l.type != null && r.type != null && l.type != r.type) {
                fail("不能拿${typeName(l.type)}和${typeName(r.type)}比较", node)
            }
            "??" -> {}
            else -> {
                requireNumber(l, node.left, "'$op'")
                requireNumber(r, node.right, "'$op'")
            }
        }
        val expr: MolangExpr = when (op) {
            "+" -> object : MolangExpr() {
                override fun eval(env: MolangEnv) = a.eval(env) + b.eval(env)
            }
            "-" -> object : MolangExpr() {
                override fun eval(env: MolangEnv) = a.eval(env) - b.eval(env)
            }
            "*" -> object : MolangExpr() {
                override fun eval(env: MolangEnv) = a.eval(env) * b.eval(env)
            }
            "/" -> object : MolangExpr() {
                // 基岩版除零得 0，不抛错也不出 NaN（NaN 写进骨骼会让模型消失）
                override fun eval(env: MolangEnv): Double {
                    val d = b.eval(env)
                    return if (d == 0.0) 0.0 else a.eval(env) / d
                }
            }
            "<" -> object : MolangExpr() {
                override fun eval(env: MolangEnv) = if (a.eval(env) < b.eval(env)) 1.0 else 0.0
            }
            "<=" -> object : MolangExpr() {
                override fun eval(env: MolangEnv) = if (a.eval(env) <= b.eval(env)) 1.0 else 0.0
            }
            ">" -> object : MolangExpr() {
                override fun eval(env: MolangEnv) = if (a.eval(env) > b.eval(env)) 1.0 else 0.0
            }
            ">=" -> object : MolangExpr() {
                override fun eval(env: MolangEnv) = if (a.eval(env) >= b.eval(env)) 1.0 else 0.0
            }
            "==" -> object : MolangExpr() {
                override fun eval(env: MolangEnv) = if (a.eval(env) == b.eval(env)) 1.0 else 0.0
            }
            "!=" -> object : MolangExpr() {
                override fun eval(env: MolangEnv) = if (a.eval(env) != b.eval(env)) 1.0 else 0.0
            }
            "&&" -> object : MolangExpr() {
                override fun eval(env: MolangEnv) = if (a.eval(env) != 0.0 && b.eval(env) != 0.0) 1.0 else 0.0
            }
            "||" -> object : MolangExpr() {
                override fun eval(env: MolangEnv) = if (a.eval(env) != 0.0 || b.eval(env) != 0.0) 1.0 else 0.0
            }
            "??" -> {
                val left = node.left
                if (left is PathRef && left.namespace == "variable") {
                    val id = MolangSymbolTable.VARIABLES.id(left.name)
                    object : MolangExpr() {
                        override fun eval(env: MolangEnv) = if (env.variables.isSet(id)) env.variables[id] else b.eval(env)
                    }
                } else {
                    a
                }
            }
            else -> fail("未知运算符 '$op'", node)
        }
        val type = when (op) {
            "??" -> l.type ?: r.type
            else -> MolangType.NUMBER
        }
        return Typed(fold(expr, a, b), type)
    }

    private fun compileConditional(node: Conditional): Typed {
        val c = compile(node.cond)
        requireNumber(c, node.cond, "条件")
        val t = compile(node.then)
        val o = node.otherwise?.let { compile(it) }
        if (o != null && t.type != null && o.type != null && t.type != o.type) {
            fail("条件两个分支的类型不一致", node)
        }
        val cond = c.expr
        val then = t.expr
        val otherwise = o?.expr ?: ConstExpr.ZERO
        if (cond.isConstant) {
            return if (cond.eval(CONST_ENV) != 0.0) t else (o ?: Typed(ConstExpr.ZERO, MolangType.NUMBER))
        }
        return Typed(object : MolangExpr() {
            override fun eval(env: MolangEnv) = if (cond.eval(env) != 0.0) then.eval(env) else otherwise.eval(env)
        }, t.type ?: o?.type)
    }

    private fun compileAssign(node: Assign): Typed {
        val value = compile(node.value)
        val inner = value.expr
        val target = node.target
        return when (target.namespace) {
            "variable" -> {
                if (!options.allowAssign) fail("这里不能给参数赋值", node)
                declaredVariable(target)
                val id = MolangSymbolTable.VARIABLES.id(target.name)
                Typed(object : MolangExpr() {
                    override fun eval(env: MolangEnv): Double {
                        val v = inner.eval(env)
                        env.variables[id] = v
                        return v
                    }
                }, value.type)
            }
            else -> {
                usesTemps = true
                val id = MolangSymbolTable.TEMPS.id(target.name)
                Typed(object : MolangExpr() {
                    override fun eval(env: MolangEnv): Double {
                        val v = inner.eval(env)
                        env.setTemp(id, v)
                        return v
                    }
                }, value.type)
            }
        }
    }

    private fun requireNumber(t: Typed, node: Node, what: String) {
        if (t.type == MolangType.STRING) fail("$what 不能用字符串", node)
    }

    private fun typeName(type: MolangType): String = if (type == MolangType.STRING) "字符串" else "数字"

    /** 全部操作数是常量时就地求值，换成常量节点 */
    private fun fold(expr: MolangExpr, vararg operands: MolangExpr): MolangExpr {
        if (operands.all { it.isConstant } && expr !is ConstExpr) {
            return ConstExpr(expr.eval(CONST_ENV))
        }
        return expr
    }

    private companion object {
        /** 常量折叠用的空环境：常量子树不会读它 */
        val CONST_ENV = MolangEnv()
    }
}
