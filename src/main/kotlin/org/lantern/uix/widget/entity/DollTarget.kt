package org.lantern.uix.widget.entity

import java.util.UUID

/** `entity` 键解析出的目标；含还没替换的 `%变量%` 或认不出时为 [None]，什么都不画。 */
sealed interface DollTarget {

    /** 玩家自己 */
    data object Self : DollTarget

    /** 准星指着的实体 */
    data object Crosshair : DollTarget

    data class ById(val uuid: UUID) : DollTarget

    /** 玩家名（PAPI 变量多数给名字），经 Tab 列表换成 UUID */
    data class ByName(val name: String) : DollTarget

    data object None : DollTarget

    companion object {
        const val SELF = "self"
        const val TARGET = "target"

        private val PLAYER_NAME = Regex("[A-Za-z0-9_]{1,16}")

        fun parse(source: String): DollTarget {
            val value = source.trim()
            return when {
                value.isEmpty() || value.contains('%') -> None
                value.equals(SELF, ignoreCase = true) -> Self
                value.equals(TARGET, ignoreCase = true) -> Crosshair
                value.length == 36 && value.count { it == '-' } == 4 ->
                    runCatching { UUID.fromString(value) }.getOrNull()?.let { ById(it) } ?: None
                PLAYER_NAME.matches(value) -> ByName(value)
                else -> None
            }
        }
    }
}
