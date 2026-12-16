package org.lantern.worldimage

import com.google.gson.JsonObject
import org.lantern.core.image.ImageVars
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * 挂载实例的组装：输出要满足客户端 WorldImageCodec.parseInstance 的契约——
 * 有 id、template、bind.entity，没有 age（绑定实体的无寿命实例在客户端是常驻）
 */
class AttachedImageJsonTest {

    private val entity = UUID.fromString("5f1c3a2e-8b4d-4c1a-9e2f-0a1b2c3d4e5f")

    @Test
    fun `instance binds the entity and keeps overrides`() {
        val overrides = AttachedImageJson.overrides(
            mapOf("text" to "§6[VIP] %player_name%", "scale" to 1.5, "offset" to listOf(0, 0.75, 0), "shadow" to null)
        )
        val json = AttachedImageJson.instance(entity, "title", "vip_title", overrides)

        assertEquals("attach-$entity-title", json.get("id").asString)
        assertEquals("vip_title", json.get("template").asString)
        assertEquals(entity.toString(), json.getAsJsonObject("bind").get("entity").asString)
        assertEquals("§6[VIP] %player_name%", json.get("text").asString)
        assertEquals(1.5, json.get("scale").asDouble)
        assertEquals(0.75, json.getAsJsonArray("offset").get(1).asDouble)
        assertFalse(json.has("shadow"))
        assertFalse(json.has("age"))
    }

    @Test
    fun `reserved keys in overrides are ignored`() {
        val overrides = JsonObject()
        overrides.addProperty("id", "hijack")
        overrides.addProperty("template", "other")
        overrides.addProperty("age", 20)
        overrides.add("bind", JsonObject().also { it.addProperty("player", "Steve") })
        val json = AttachedImageJson.instance(entity, "title", "vip_title", overrides)

        assertEquals("attach-$entity-title", json.get("id").asString)
        assertEquals("vip_title", json.get("template").asString)
        assertEquals(entity.toString(), json.getAsJsonObject("bind").get("entity").asString)
        assertFalse(json.has("age"))
    }

    @Test
    fun `text comes from the override first then the template`() {
        val template = JsonObject().also { it.addProperty("text", "Lv.%player_level%") }
        val plain = AttachedImageJson.instance(entity, "title", "vip_title", null)
        assertEquals("Lv.%player_level%", AttachedImageJson.text(plain, template))
        assertEquals(listOf("player_level"), ImageVars.tokens(AttachedImageJson.text(plain, template)!!))

        val overridden = AttachedImageJson.instance(
            entity, "title", "vip_title", JsonObject().also { it.addProperty("text", "[%guild%]") }
        )
        assertEquals("[%guild%]", AttachedImageJson.text(overridden, template))
        assertNull(AttachedImageJson.text(plain, JsonObject()))
    }
}
