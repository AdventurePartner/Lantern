package org.lantern.core.protocol

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.internal.LazilyParsedNumber
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.math.BigDecimal
import java.math.BigInteger
import kotlin.test.Test

/**
 * 给 pumpkin/ 下的 Rust 移植导出对照样例：每个样例的载荷（数字带 Java 类型标注）、包体字节、整帧字节与字段表缺口，
 * 外加 C2S 编码样例。只在设置了 LANTERN_GOLDEN_OUT 时写文件，平时是空跑。测试的工作目录是 common-core/，
 * 所以要给绝对路径（仓库根目录下执行）：
 *
 *   LANTERN_GOLDEN_OUT="$PWD/pumpkin/lantern-protocol/tests/golden" ./gradlew :common-core:test --tests '*GoldenFixtureExport*' --rerun
 */
class GoldenFixtureExport {

    @Test
    fun `export golden fixtures for the Rust port`() {
        val out = System.getenv("LANTERN_GOLDEN_OUT")?.takeIf { it.isNotBlank() } ?: return
        val root = JsonObject()
        root.addProperty("protocolVersion", LanternProtocol.PROTOCOL_VERSION)
        root.addProperty("fingerprint", PacketSchemas.fingerprint())
        val samples = JsonArray()
        (PacketSamples.all() + extraSamples()).forEach { (packetId, payload) ->
            val misses = JsonArray()
            val body = LanternProtocol.encodeBody(packetId, payload) { misses.add(it) }
            val frame = LanternProtocol.encodeS2C(packetId, payload)
            samples.add(JsonObject().also {
                it.addProperty("id", packetId)
                it.add("payload", typed(payload))
                // 未压缩帧 = packetId + 包体，只有压缩帧才另存包体
                if (frame.size != body.size + 1) it.addProperty("body", hex(body))
                it.addProperty("frame", hex(frame))
                it.add("misses", misses)
            })
        }
        root.add("samples", samples)
        root.add("c2s", c2sSamples())
        root.add("gson", gsonSamples())
        root.addProperty("protocolInfo", hex(LanternProtocol.encodeProtocolInfo()))

        val dir = File(out).also { it.mkdirs() }
        File(dir, "protocol-samples.json").writeText(
            GsonBuilder().disableHtmlEscaping().serializeNulls().create().toJson(root),
            Charsets.UTF_8
        )
    }

    /** 覆盖 PacketSamples 没走到的编码分支：字段表缺口、非标准数字类型、null 处理、UUID 压缩 */
    private fun extraSamples(): List<Pair<Int, JsonObject>> = listOf(
        // Integral 字段给了 Double、choice 取值不在表里：整字段带键名进附加字段区
        29 to obj {
            it.addProperty("uuid", "5f1c3a2e-8b4d-4c1a-9e2f-0a1b2c3d4e5f")
            it.addProperty("instance", 5.0)
            it.addProperty("op", "sometimes")
            it.addProperty("value", 1.5f)
        },
        // 嵌套记录里多出的键
        8 to obj {
            val costumes = JsonArray()
            costumes.add(obj { costume ->
                costume.addProperty("id", "a")
                costume.addProperty("extra-field", 3)
                costume.add("offset", obj { offset ->
                    offset.addProperty("x", 1.0)
                    offset.addProperty("unknown", true)
                })
            })
            it.add("costumes", costumes)
        },
        // 类型化列表里有 null：整个字段走通用编码
        9 to obj {
            val removals = JsonArray()
            removals.add(obj { r -> r.addProperty("uuid", "0b6e2c4d-1f3a-4b5c-8d7e-9f0a1b2c3d4e") })
            removals.add(JsonNull.INSTANCE)
            it.add("removals", removals)
            it.add("assignments", JsonArray())
        },
        // map 字段里的 null 值被丢掉
        13 to obj {
            it.addProperty("screen-id", "hud")
            it.add("values", obj { values ->
                values.addProperty("a", "1")
                values.add("b", JsonNull.INSTANCE)
                values.addProperty("c", "3")
            })
        },
        // Num 列表里 Integer 与 Double 混用
        20 to obj {
            it.addProperty("follower", "5f1c3a2e-8b4d-4c1a-9e2f-0a1b2c3d4e5f")
            val offset = JsonArray()
            offset.add(1)
            offset.add(0.25)
            offset.add(1.0E10)
            it.add("offset", offset)
        },
        99 to obj { it.addProperty("full", true) },
        5 to obj {
            it.add("numbers", JsonArray().also { array ->
                array.add(BigInteger("123456789012345678901234567890"))
                array.add(BigDecimal("1.50"))
                array.add(LazilyParsedNumber("2.5e3"))
                array.add(-0.0)
                array.add(Double.NaN)
                array.add(Double.POSITIVE_INFINITY)
                array.add(1.0E300)
                array.add(0.1)
                array.add(0.5)
                array.add(-0.0f)
                array.add(Float.NaN)
                array.add(Long.MIN_VALUE)
                array.add(Long.MAX_VALUE)
                array.add(9.223372036854775807E18)
                array.add(-12345678.0)
                array.add(3.4028235E38)
                array.add(1.0E-45)
            })
            it.add("strings", JsonArray().also { array ->
                array.add("5F1C3A2E-8B4D-4C1A-9E2F-0A1B2C3D4E5F")
                array.add("5f1c3a2e-8b4d-4c1a-9e2f-0a1b2c3d4e5f")
                array.add("5f1c3a2e8b4d4c1a9e2f0a1b2c3d4e5f")
                array.add("😀 表情 \u0000 nul")
                array.add("repeat")
                array.add("repeat")
                array.add("")
            })
            it.add("nulls", JsonArray().also { array ->
                array.add(JsonNull.INSTANCE)
                array.add(obj { inner ->
                    inner.add("dropped", JsonNull.INSTANCE)
                    inner.addProperty("kept", false)
                })
            })
            it.add("dropped-member", JsonNull.INSTANCE)
            var nested: JsonElement = JsonPrimitive("leaf")
            repeat(20) { depth -> nested = obj { level -> level.add("d$depth", nested) } }
            it.add("nested", nested)
            it.addProperty("repeat", "repeat")
        },
        // 压缩分支
        5 to PacketSamples.uiScreens(6)
    )

    private fun c2sSamples(): JsonArray {
        val array = JsonArray()
        fun keyboard(bytes: ByteArray, packet: KeyboardC2SPacket?) = array.add(JsonObject().also {
            it.addProperty("kind", "keyboard")
            it.addProperty("bytes", hex(bytes))
            it.add("expected", packet?.let { p ->
                obj { e ->
                    e.addProperty("key", p.key)
                    e.addProperty("press", p.press)
                    e.addProperty("inGui", p.inGui)
                }
            } ?: JsonNull.INSTANCE)
        })
        fun actionStart(bytes: ByteArray) = array.add(JsonObject().also {
            it.addProperty("kind", "actionStart")
            it.addProperty("bytes", hex(bytes))
            it.add("expected", LanternProtocol.decodeActionStartC2S(bytes)?.let { p ->
                obj { e ->
                    e.addProperty("action", p.action)
                    e.addProperty("step", p.step)
                    e.addProperty("direction", p.direction)
                    e.addProperty("instance", p.instance.toString())
                    e.addProperty("length", Integer.toHexString(java.lang.Float.floatToRawIntBits(p.length)))
                }
            } ?: JsonNull.INSTANCE)
        })
        fun actionRequest(bytes: ByteArray) = array.add(JsonObject().also {
            it.addProperty("kind", "actionRequest")
            it.addProperty("bytes", hex(bytes))
            it.add("expected", LanternProtocol.decodeActionRequestC2S(bytes)?.let { p ->
                obj { e ->
                    e.addProperty("action", p.action)
                    e.addProperty("direction", p.direction)
                }
            } ?: JsonNull.INSTANCE)
        })
        fun actionFinish(bytes: ByteArray) = array.add(JsonObject().also {
            it.addProperty("kind", "actionFinish")
            it.addProperty("bytes", hex(bytes))
            it.add("expected", LanternProtocol.decodeActionFinishC2S(bytes)?.let { p ->
                obj { e ->
                    e.addProperty("uuid", p.uuid)
                    e.addProperty("instance", p.instance.toString())
                    e.addProperty("length", Integer.toHexString(java.lang.Float.floatToRawIntBits(p.length)))
                }
            } ?: JsonNull.INSTANCE)
        })
        fun uiScript(bytes: ByteArray) = array.add(JsonObject().also {
            it.addProperty("kind", "uiScript")
            it.addProperty("bytes", hex(bytes))
            it.add("expected", LanternProtocol.decodeUiScriptC2S(bytes)?.let { p ->
                obj { e ->
                    e.addProperty("screenId", p.screenId)
                    e.addProperty("name", p.name)
                    e.addProperty("data", p.data)
                }
            } ?: JsonNull.INSTANCE)
        })

        listOf(
            LanternProtocol.encodeKeyboardC2S("ctrl+k", true, true),
            LanternProtocol.encodeKeyboardC2S("key.keyboard.r", false, false),
            LanternProtocol.encodeKeyboardC2S("按键", true, false),
            // 旧客户端不写 inGui
            data { out ->
                out.writeByte(LanternProtocol.C2S_KEYBOARD_PACKET_TYPE)
                out.writeInt(1)
                out.write("o".toByteArray())
                out.writeBoolean(true)
            },
            data { out ->
                out.writeByte(LanternProtocol.C2S_KEYBOARD_PACKET_TYPE)
                out.writeInt(Int.MAX_VALUE)
                out.writeBoolean(true)
            },
            data { out ->
                out.writeByte(LanternProtocol.C2S_KEYBOARD_PACKET_TYPE)
                out.writeInt(3)
                out.write("abc".toByteArray())
            }
        ).forEach { keyboard(it, LanternProtocol.decodeKeyboardC2S(it)) }

        listOf(
            LanternProtocol.encodeActionStartC2S("翻滚", 0, "forward_left", (1L shl 40) + 1, 0.6f),
            LanternProtocol.encodeActionStartC2S("😀\u0000", 255, "none", -1L, 0f),
            LanternProtocol.encodeActionStartC2S("", 0, "none", 1L, 1f),
            LanternProtocol.encodeActionStartC2S("a", 1, "d".repeat(33), 1L, 1f),
            LanternProtocol.encodeActionStartC2S("a".repeat(128), 1, "d".repeat(32), Long.MAX_VALUE, Float.NaN),
            byteArrayOf(5, 0, 2, 0x41)
        ).forEach { actionStart(it) }
        listOf(
            LanternProtocol.encodeActionRequestC2S("重击", "none"),
            LanternProtocol.encodeActionRequestC2S("a".repeat(129), "none"),
            byteArrayOf(6, 0, 1, 0x41)
        ).forEach { actionRequest(it) }
        listOf(
            LanternProtocol.encodeActionFinishC2S("5f1c3a2e-8b4d-4c1a-9e2f-0a1b2c3d4e5f", 77L, 1.25f),
            LanternProtocol.encodeActionFinishC2S("x", 1L, Float.NaN),
            LanternProtocol.encodeActionFinishC2S("x", 1L, -1f),
            LanternProtocol.encodeActionFinishC2S("", 1L, 1f)
        ).forEach { actionFinish(it) }

        listOf(
            LanternProtocol.encodeUiScriptC2S("shop", "buy", """{"item":"钻石剑","count":2}""")!!,
            LanternProtocol.encodeUiScriptC2S("shop", "refresh", "null")!!,
            data { out ->
                out.writeByte(LanternProtocol.C2S_UI_SCRIPT_PACKET_TYPE)
                out.writeUTF("shop")
                out.writeUTF("buy")
                out.writeInt(Int.MAX_VALUE)
            }
        ).forEach { uiScript(it) }
        return array
    }

    /**
     * 界面脚本消息与 /lantern uisend 的数据用 JsonParser.parseString（宽松模式）解析，
     * 结果原样进 packet 24：解析结果或报错都要对得上
     */
    private fun gsonSamples(): JsonArray {
        val inputs = listOf(
            """{"item":"钻石剑","count":2}""",
            "null",
            "",
            "   ",
            """{a:1, 'b': [1,,2], c=>x; d: 1.50}""",
            "[1,]",
            "[,]",
            "[]",
            "{}",
            "true",
            "TRUE",
            "tRuE",
            "nULL",
            "01",
            "-0",
            "1.",
            ".5",
            "+1",
            "1e5",
            "1E+5",
            "-1.5e-3",
            "NaN",
            "-Infinity",
            "\"\\u00e9\\n\\t\\/\"",
            "'single \"quoted\"'",
            """{"a":1}garbage""",
            "null garbage",
            "[1 2]",
            """{"a" 1}""",
            "// comment\n{\"x\":1}",
            "# hash\n[1]",
            "/* block */ 2",
            ")]}'\n{\"a\":1}",
            """{"dup":1,"dup":2,"z":3}""",
            "{,}",
            """{"a":1,}""",
            "[1;2]",
            """{"a"=1}""",
            "abc def",
            "unquoted",
            "\"unterminated",
            """{"a":}""",
            "\"\\x\"",
            "{\"emoji\":\"\\ud83d\\ude00\"}",
            "123456789012345678901234567890",
            "9223372036854775808",
            "-9223372036854775808",
            "[true, false, null, 1, \"s\", {\"n\": [[]]}]",
            "abc\"def",
            "a/b",
            "{\"k\": v w}",
            "[\"a\"\"b\"]"
        )
        val array = JsonArray()
        inputs.forEach { input ->
            array.add(JsonObject().also {
                it.addProperty("input", input)
                val parsed = runCatching { com.google.gson.JsonParser.parseString(input) }
                if (parsed.isSuccess) {
                    it.add("parsed", typed(parsed.getOrThrow()))
                } else {
                    it.addProperty("error", true)
                }
            })
        }
        return array
    }

    private fun data(write: (DataOutputStream) -> Unit): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use(write)
        return bytes.toByteArray()
    }

    /** 数字按 Java 类型标注；对象写成键值对列表以保留顺序 */
    private fun typed(element: JsonElement): JsonElement = when {
        element.isJsonNull -> JsonNull.INSTANCE
        element.isJsonObject -> JsonObject().also { out ->
            val members = JsonArray()
            element.asJsonObject.entrySet().forEach { (key, value) ->
                members.add(JsonArray().also { pair ->
                    pair.add(key)
                    pair.add(typed(value))
                })
            }
            out.add("\$o", members)
        }
        element.isJsonArray -> JsonArray().also { out -> element.asJsonArray.forEach { out.add(typed(it)) } }
        else -> {
            val primitive = element.asJsonPrimitive
            if (!primitive.isNumber) {
                primitive
            } else {
                when (val number = primitive.asNumber) {
                    is Int, is Long, is Short, is Byte -> tag("\$i", number.toLong().toString())
                    is Float -> tag("\$f", Integer.toHexString(java.lang.Float.floatToRawIntBits(number)))
                    is Double -> tag("\$d", java.lang.Long.toHexString(java.lang.Double.doubleToRawLongBits(number)))
                    else -> tag("\$n", number.toString())
                }
            }
        }
    }

    private fun tag(name: String, value: String): JsonObject = JsonObject().also { it.addProperty(name, value) }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private inline fun obj(build: (JsonObject) -> Unit): JsonObject = JsonObject().also(build)
}
