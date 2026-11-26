package org.lantern.core.animgraph.runtime

/**
 * 触发器缓冲。每次触发带一个递增序号，在 [buffer] 秒内有效（充当输入缓冲）；
 * 各个消费者（每台状态机、动作调度）各自记住消费过的序号，同一次触发每个消费者只响应一次，
 * 互不抢占——基础层的状态机用了 jump，不影响另一层也对 jump 做出反应
 */
class Triggers {

    private class Fired(var seq: Long, var expiresAt: Double)

    private val fired = HashMap<String, Fired>()
    private var seq = 0L

    fun fire(name: String, now: Double, buffer: Double = DEFAULT_BUFFER) {
        val f = fired.getOrPut(name) { Fired(0L, 0.0) }
        f.seq = ++seq
        f.expiresAt = now + buffer
    }

    /** 某消费者是否还有没响应过的、未过期的这个触发 */
    fun pending(name: String, consumer: Consumer, now: Double): Boolean {
        val f = fired[name] ?: return false
        return f.seq > consumer.seen(name) && now <= f.expiresAt
    }

    /** 当前有效的触发序号（没有为 0） */
    fun seqOf(name: String, now: Double): Long {
        val f = fired[name] ?: return 0L
        return if (now <= f.expiresAt) f.seq else 0L
    }

    fun consume(name: String, consumer: Consumer) {
        val f = fired[name] ?: return
        consumer.mark(name, f.seq)
    }

    /** 调试叠层：当前有效的触发器 */
    fun active(now: Double): List<String> = fired.filter { now <= it.value.expiresAt }.keys.toList()

    fun clear() = fired.clear()

    /** 一个消费者的已响应记录 */
    class Consumer {
        private val seen = HashMap<String, Long>()
        fun seen(name: String): Long = seen[name] ?: 0L
        fun mark(name: String, seq: Long) {
            seen[name] = seq
        }
    }

    companion object {
        const val DEFAULT_BUFFER = 0.1
    }
}
