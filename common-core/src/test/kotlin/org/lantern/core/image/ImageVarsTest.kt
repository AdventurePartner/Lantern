package org.lantern.core.image

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ImageVarsTest {

    private val values = mapOf("level" to "42", "guild" to "晨星", "player_name" to "Steve")

    @Test
    fun `tokens are distinct and in order`() {
        assertEquals(listOf("guild", "level"), ImageVars.tokens("[%guild%] Lv.%level% %guild%"))
        assertEquals(emptyList(), ImageVars.tokens("没有变量"))
    }

    @Test
    fun `percent signs around whitespace are plain text`() {
        assertEquals(emptyList(), ImageVars.tokens("暴击 50% 到 80%"))
        assertEquals("暴击 50% 到 80%", ImageVars.substitute("暴击 50% 到 80%", values::get))
        assertEquals("%%", ImageVars.substitute("%%", values::get))
    }

    @Test
    fun `known keys are replaced and unknown ones stay literal`() {
        assertEquals("[晨星] Lv.42", ImageVars.substitute("[%guild%] Lv.%level%", values::get))
        assertEquals("Lv.%rank%", ImageVars.substitute("Lv.%rank%", values::get))
        assertEquals("Steve 50%", ImageVars.substitute("%player_name% 50%", values::get))
    }

    @Test
    fun `a stray percent does not swallow the next token`() {
        assertEquals("100% 42", ImageVars.substitute("100% %level%", values::get))
        assertEquals(listOf("level"), ImageVars.tokens("100% %level%"))
    }

    @Test
    fun `text without percent is returned as is`() {
        val text = "纯文字"
        assertSame(text, ImageVars.substitute(text, values::get))
    }
}
