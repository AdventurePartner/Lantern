package org.lantern.core.animgraph.molang

import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** 编译期类型：只用于报错（拿字符串做算术、字符串和数字比较），运行期一律是 double */
enum class MolangType { NUMBER, STRING }

/**
 * 编译后的表达式。求值只读写 [MolangEnv]，不碰任何全局状态，
 * 同一份表达式可以被所有实体共用
 */
abstract class MolangExpr {
    abstract fun eval(env: MolangEnv): Double

    /** 常量表达式在编译期就折叠好了，调用方可以据此跳过逐帧求值 */
    open val isConstant: Boolean get() = false

    fun evalBool(env: MolangEnv): Boolean = eval(env) != 0.0
}

class ConstExpr(@JvmField val value: Double) : MolangExpr() {
    override fun eval(env: MolangEnv): Double = value
    override val isConstant: Boolean get() = true

    companion object {
        @JvmField val ZERO = ConstExpr(0.0)
        @JvmField val ONE = ConstExpr(1.0)
    }
}

/**
 * 字符串驻留：字符串常量和字符串类 query（物品类型、使用动作）在运行期都是 double，
 * 编码成 [BASE] + 驻留序号，`==` 直接比数值。BASE 取 2^52，再大的合法数值也碰不到
 */
object MolangStrings {
    private const val BASE = 4503599627370496.0
    private val ids = ConcurrentHashMap<String, Int>()
    private val names = CopyOnWriteArrayList<String>()

    @JvmStatic
    fun intern(value: String): Double {
        val id = ids[value] ?: synchronized(this) {
            ids[value] ?: names.size.also {
                names.add(value)
                ids[value] = it
            }
        }
        return BASE + id
    }

    /** 反查字符串；不是驻留值返回 null */
    @JvmStatic
    fun lookup(value: Double): String? {
        val index = value - BASE
        if (index < 0 || index != Math.floor(index)) return null
        return names.getOrNull(index.toInt())
    }

    @JvmField val NONE: Double = intern("none")
}

/**
 * 变量名登记表（`v.*` 与 `t.*` 各一份）。名字在编译期换成下标，
 * 运行期按下标读写数组；登记是全局的，所以剪辑关键帧不必知道自己会被哪张图使用
 */
class MolangSymbolTable {
    private val ids = ConcurrentHashMap<String, Int>()
    private val names = CopyOnWriteArrayList<String>()

    fun id(name: String): Int = ids[name] ?: synchronized(this) {
        ids[name] ?: names.size.also {
            names.add(name)
            ids[name] = it
        }
    }

    fun find(name: String): Int? = ids[name]

    fun name(id: Int): String? = names.getOrNull(id)

    val size: Int get() = names.size

    companion object {
        @JvmField val VARIABLES = MolangSymbolTable()
        @JvmField val TEMPS = MolangSymbolTable()
    }
}

/** 每个实体一份的 `v.*` 存储。未设置的变量读作 0，`??` 据 [isSet] 判断是否回落 */
class VariableStore {
    private var values = DoubleArray(16)
    private var present = BooleanArray(16)

    operator fun get(id: Int): Double = if (id < values.size) values[id] else 0.0

    fun isSet(id: Int): Boolean = id < present.size && present[id]

    operator fun set(id: Int, value: Double) {
        ensure(id)
        values[id] = value
        present[id] = true
    }

    fun clear(id: Int) {
        if (id < values.size) {
            values[id] = 0.0
            present[id] = false
        }
    }

    fun clearAll() {
        java.util.Arrays.fill(values, 0.0)
        java.util.Arrays.fill(present, false)
    }

    /** 已设置变量的快照（调试叠层用） */
    fun snapshot(): Map<String, Double> {
        val out = LinkedHashMap<String, Double>()
        for (i in present.indices) {
            if (present[i]) out[MolangSymbolTable.VARIABLES.name(i) ?: "#$i"] = values[i]
        }
        return out
    }

    private fun ensure(id: Int) {
        if (id < values.size) return
        var size = values.size
        while (size <= id) size *= 2
        values = values.copyOf(size)
        present = present.copyOf(size)
    }
}

/** 带参数 query（`q.item_name_has('法杖')` 等）的宿主实现；参数按 double 传，字符串参数用 [MolangStrings.lookup] 还原 */
fun interface MolangFunctions {
    fun call(function: MolangQueries.Function, args: DoubleArray): Double

    companion object {
        @JvmField val NONE = MolangFunctions { _, _ -> 0.0 }
    }
}

/**
 * 求值环境：一个实体一帧一份（可复用）。
 * query 值由运行时每帧写进 [queries]（下标见 [MolangQueries]），带参数 query 经 [functions] 回调
 */
class MolangEnv {
    @JvmField val queries = DoubleArray(MolangQueries.valueCount)
    @JvmField var variables = VariableStore()
    @JvmField var temps = DoubleArray(8)
    @JvmField var functions: MolangFunctions = MolangFunctions.NONE
    @JvmField var random: Random = Random()

    internal var returning = false
    internal var returnValue = 0.0

    fun query(q: MolangQueries.Query): Double = queries[q.id]

    fun setQuery(q: MolangQueries.Query, value: Double) {
        queries[q.id] = value
    }

    fun setQuery(q: MolangQueries.Query, value: Boolean) {
        queries[q.id] = if (value) 1.0 else 0.0
    }

    fun setQuery(q: MolangQueries.Query, value: String?) {
        queries[q.id] = MolangStrings.intern(value ?: "none")
    }

    internal fun temp(id: Int): Double = if (id < temps.size) temps[id] else 0.0

    internal fun setTemp(id: Int, value: Double) {
        if (id >= temps.size) {
            var size = temps.size
            while (size <= id) size *= 2
            temps = temps.copyOf(size)
        }
        temps[id] = value
    }
}
