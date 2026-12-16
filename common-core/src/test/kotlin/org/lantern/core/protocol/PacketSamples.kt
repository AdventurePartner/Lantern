package org.lantern.core.protocol

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.util.UUID

/** 按 bukkit NetworkHandler 的写法拼出来的样例包（字段名、Java 数字类型都照抄） */
object PacketSamples {
    private val ENTITY = UUID.fromString("5f1c3a2e-8b4d-4c1a-9e2f-0a1b2c3d4e5f").toString()
    private val PLAYER = UUID.fromString("0b6e2c4d-1f3a-4b5c-8d7e-9f0a1b2c3d4e").toString()

    fun all(): List<Pair<Int, JsonObject>> = listOf(
        1 to characters(30),
        2 to entityModels(),
        3 to keys(),
        4 to itemIcons(),
        5 to uiScreens(),
        6 to obj { it.addProperty("screen-id", "main_menu") },
        7 to obj { it.addProperty("key", "s3cr3t-key") },
        8 to costumes(),
        9 to costumeAssignments(),
        10 to blockModels(),
        11 to blockPositions(50),
        12 to blockUpdate("add"),
        12 to blockUpdate("remove"),
        13 to placeholder(),
        14 to chatChannels(),
        18 to obj {
            it.addProperty("action", "shoulder")
            it.addProperty("enabled", true)
            it.addProperty("offset-x", -0.75)
            it.addProperty("offset-y", 0.2)
            it.addProperty("distance", 4.0)
        },
        18 to cameraLock(),
        18 to obj {
            it.addProperty("action", "lock")
            it.addProperty("entity", ENTITY)
            it.addProperty("smooth", 0.3)
            it.addProperty("duration", 0.0)
            it.addProperty("sync", false)
        },
        18 to obj { it.addProperty("action", "unlock") },
        18 to obj {
            it.addProperty("action", "shake")
            it.addProperty("amplitude", 0.3)
            it.addProperty("frequency", 8.0)
            it.addProperty("duration", 0.5)
            it.addProperty("decay", true)
        },
        18 to obj {
            it.addProperty("action", "fov")
            it.addProperty("value", 90.0)
            it.addProperty("transition", 1.0)
        },
        18 to obj {
            it.addProperty("action", "offset")
            it.addProperty("pitch", 0.0)
            it.addProperty("yaw", 12.5)
            it.addProperty("roll", -3.0)
            it.addProperty("transition", 2.0)
        },
        18 to cameraPath(),
        18 to obj {
            it.addProperty("action", "watch")
            it.add("pos", xyz(10.5, 70.0, -3.25))
            it.add("look", xyz(0.0, 64.0, 0.0))
            it.addProperty("duration", 3.0)
            it.addProperty("smooth", 1.0)
        },
        // 动作轨道的相机参数直接来自 YAML：数字可能是 Integer 也可能是 Double
        18 to obj {
            it.addProperty("action", "shake")
            it.addProperty("amplitude", 0.2)
            it.addProperty("frequency", 10)
            it.addProperty("duration", 1)
        },
        20 to obj {
            it.addProperty("follower", ENTITY)
            it.addProperty("host", PLAYER)
            val offset = JsonArray()
            offset.add(0.0)
            offset.add(1.8)
            offset.add(-0.25)
            it.add("offset", offset)
            it.addProperty("rotate", true)
            it.addProperty("visible", true)
            it.addProperty("durationMs", 0L)
        },
        20 to obj { it.addProperty("follower", ENTITY) },
        21 to obj {
            it.addProperty("id", "skill:dash")
            val locks = JsonArray()
            locks.add("move")
            locks.add("jump")
            it.add("locks", locks)
            it.addProperty("durationMs", 1500L)
        },
        21 to obj {
            it.addProperty("clear", true)
            it.addProperty("id", "skill:dash")
        },
        22 to worldImages(),
        23 to obj {
            it.addProperty("action", "spawn")
            val images = JsonArray()
            images.add(obj { image ->
                image.addProperty("id", "marker-1")
                image.addProperty("template", "quest_marker")
                image.add("pos", xyz(1.5, 65.0, -20.5))
            })
            it.add("images", images)
        },
        23 to obj { it.addProperty("action", "clear") },
        24 to obj {
            it.addProperty("screen-id", "shop")
            it.addProperty("event", "stock")
            it.add("data", obj { data ->
                data.addProperty("item", "diamond_sword")
                data.addProperty("left", 3)
                val tags = JsonArray()
                tags.add("sale")
                tags.add(1.5)
                data.add("tags", tags)
            })
        },
        // 不带数据（data 为 null 时 Gson 不写这个键）
        24 to obj {
            it.addProperty("screen-id", "shop")
            it.addProperty("event", "refresh")
        },
        25 to animDefs(),
        26 to animParams(),
        26 to obj {
            it.addProperty("uuid", PLAYER)
            it.add("values", JsonObject())
            val clear = JsonArray()
            clear.add("class")
            it.add("clear", clear)
        },
        27 to obj {
            it.addProperty("uuid", ENTITY)
            it.addProperty("trigger", "roar")
        },
        28 to actionPlay(),
        // 临时动作（lanternanim）
        28 to obj {
            it.addProperty("uuid", ENTITY)
            it.addProperty("step", 0)
            it.addProperty("direction", "none")
            it.addProperty("instance", 4321L)
            it.addProperty("offset", 0.0f)
            it.addProperty("report", true)
            it.addProperty("clip", "咆哮")
            it.addProperty("library", "animations/boss/skeleton_king.animation.json")
            it.addProperty("slot", "full")
            it.addProperty("priority", 100)
            it.addProperty("loop", false)
            it.addProperty("speed", 1.0f)
            it.addProperty("blend-in", 0.15f)
            it.addProperty("blend-out", 0.25f)
        },
        29 to obj {
            it.addProperty("uuid", PLAYER)
            it.addProperty("instance", (1L shl 40) + 3)
            it.addProperty("op", "cancel")
        },
        29 to obj {
            it.addProperty("uuid", ENTITY)
            it.addProperty("instance", 0L)
            it.addProperty("op", "stop-action")
            it.addProperty("action", "咆哮")
        },
        29 to obj {
            it.addProperty("uuid", ENTITY)
            it.addProperty("instance", 4321L)
            it.addProperty("op", "seek")
            it.addProperty("value", 1.25f)
        },
        30 to obj { it.addProperty("enabled", true) },
        30 to obj {
            it.addProperty("enabled", false)
            it.addProperty("target", PLAYER)
        },
        31 to obj {
            it.addProperty("uuid", PLAYER)
            it.add("values", obj { values ->
                values.addProperty("player_level", "42")
                values.addProperty("guild", "\uE101 晨星")
            })
            it.add("clear", JsonArray())
            it.addProperty("reset", true)
        },
        31 to obj {
            it.addProperty("uuid", ENTITY)
            it.add("values", JsonObject())
            val clear = JsonArray()
            clear.add("hp")
            it.add("clear", clear)
            it.addProperty("reset", false)
        },
        99 to obj { it.addProperty("full", false) }
    )

    fun sized(): List<Triple<String, Int, JsonObject>> = listOf(
        Triple("op 28 action play", 28, actionPlay()),
        Triple("op 12 block add", 12, blockUpdate("add")),
        Triple("op 26 params", 26, animParams()),
        Triple("op 25 anim defs", 25, animDefs()),
        Triple("op 18 camera lock", 18, cameraLock()),
        Triple("op 1 characters x30", 1, characters(30)),
        Triple("op 2 entity models x20", 2, entityModels(20)),
        Triple("op 11 block positions x1000", 11, blockPositions(1000)),
        Triple("op 5 ui screens", 5, uiScreens(10))
    )


    fun entityModels(count: Int = 3): JsonObject {
        val array = JsonArray()
        repeat(count) { index ->
            array.add(obj {
                it.addProperty("name", "§c骷髅王 $index")
                it.addProperty("geo", "geo/boss/skeleton_king.geo.json")
                it.addProperty("texture", "textures/entity/boss/skeleton_king.png")
                // 没配动画的模型不写 graph
                if (index != 1) it.addProperty("graph", "binding:model:骷髅王")
                it.addProperty("scale", 1.5)
                it.addProperty("height", 2.4)
                it.addProperty("width", 0.9)
                it.addProperty("hidden", false)
                it.addProperty("offset-y", 0.0)
            })
        }
        return obj { it.add("models", array) }
    }

    fun uiScreens(screenCount: Int = 2): JsonObject {
        val screens = JsonArray()
        repeat(screenCount) { screenIndex ->
            screens.add(obj { screen ->
                screen.addProperty("id", "screen_$screenIndex")
                screen.addProperty("screen-type", if (screenIndex == 0) "hud" else "gui")
                screen.addProperty("match-title", "§6背包 $screenIndex")
                screen.add("styles", obj { styles ->
                    styles.add(".title", obj { rule ->
                        rule.addProperty("color", "#FFD700")
                        rule.addProperty("font-size", 12)
                    })
                })
                screen.add("root", node("panel", 0, depth = 0))
            })
        }
        return obj { it.add("screens", screens) }
    }

    private fun node(type: String, index: Int, depth: Int): JsonObject = obj { element ->
        element.addProperty("type", type)
        element.addProperty("id", "node_${depth}_$index")
        element.addProperty("x", index * 18)
        element.addProperty("y", depth * 20)
        element.addProperty("width", 160)
        element.addProperty("height", 18)
        element.addProperty("texture", "lantern:textures/gui/slot_$index.png")
        element.addProperty("text", "{health} / 20")
        element.addProperty("opacity", 0.85)
        element.add("style", obj { style ->
            style.addProperty("margin-top", 2)
            style.addProperty("display", "flex")
        })
        if (depth < 2) {
            val children = JsonArray()
            repeat(4) { children.add(node(if (it % 2 == 0) "image" else "text", it, depth + 1)) }
            element.add("children", children)
        }
    }

    fun blockPositions(count: Int): JsonObject {
        val array = JsonArray()
        repeat(count) { index ->
            array.add(obj {
                it.addProperty("x", 1200 + index % 40)
                it.addProperty("y", 64 + index % 5)
                it.addProperty("z", -800 - index / 40)
                it.addProperty("v", index % 7)
            })
        }
        return obj { it.add("positions", array) }
    }

    fun blockUpdate(action: String): JsonObject = obj {
        it.addProperty("action", action)
        it.addProperty("x", 1234)
        it.addProperty("y", 70)
        it.addProperty("z", -5678)
        if (action == "add") it.addProperty("v", 4)
    }

    fun actionPlay(): JsonObject = obj {
        it.addProperty("uuid", PLAYER)
        it.addProperty("action", "翻滚")
        it.addProperty("step", 0)
        it.addProperty("direction", "forward_left")
        it.addProperty("instance", (1L shl 40) + 7)
        it.addProperty("offset", 0.05f)
        it.addProperty("report", false)
    }

    fun animParams(): JsonObject = obj {
        it.addProperty("uuid", PLAYER)
        it.add("values", obj { values ->
            values.addProperty("class", "mage")
            values.addProperty("rage", 0.75)
            values.addProperty("stance", 2)
        })
        it.add("clear", JsonArray())
    }

    /** 动画定义：tree 字段原样走通用编码，取一小份有代表性的结构 */
    fun animDefs(): JsonObject = obj {
        it.add("defs", obj { defs ->
            defs.add("rigs", obj { rigs ->
                rigs.add("lantern:humanoid", obj { rig ->
                    rig.add("masks", obj { masks ->
                        val upper = JsonArray()
                        listOf("body", "head", "rightarm").forEach(upper::add)
                        masks.add("upper_body", upper)
                        masks.add("lower_body", obj { m -> m.addProperty("rest-of", "upper_body") })
                    })
                })
            })
            defs.add("graphs", obj { graphs ->
                graphs.add("binding:player_default", obj { graph ->
                    graph.addProperty("rig", "lantern:humanoid")
                    graph.add("clipsets", obj { sets ->
                        sets.add("default", obj { set ->
                            set.addProperty("library", "animations/player/player_default.animation.json")
                            set.add("clips", obj { clips ->
                                clips.addProperty("idle", "待机")
                                clips.addProperty("walk", "行走")
                            })
                        })
                    })
                    val layers = JsonArray()
                    layers.add(obj { layer ->
                        layer.addProperty("name", "base")
                        layer.add("node", obj { node ->
                            val options = JsonArray()
                            options.add(obj { o ->
                                o.addProperty("when", "q.is_moving")
                                o.addProperty("clip", "@walk")
                                o.addProperty("speed", "math.clamp(q.ground_speed / 4.3, 0.5, 1.5)")
                            })
                            options.add("@idle")
                            node.add("select", options)
                            node.addProperty("min-time", 0.15)
                        })
                    })
                    layers.add(obj { layer ->
                        layer.addProperty("name", "full")
                        layer.addProperty("slot", "full")
                    })
                    graph.add("layers", layers)
                    val actions = JsonArray()
                    actions.add("翻滚")
                    graph.add("actions", actions)
                })
            })
            defs.add("actions", obj { actions ->
                actions.add("翻滚", obj { action ->
                    action.addProperty("key", "left_alt")
                    action.addProperty("slot", "full")
                    action.addProperty("priority", 50)
                    action.addProperty("cooldown", 0.8)
                    action.add("clip", obj { clip ->
                        clip.add("by-direction", obj { d ->
                            d.addProperty("forward", "前翻滚")
                            d.addProperty("backward", "后翻滚")
                        })
                    })
                    action.add("windows", obj { w ->
                        val range = JsonArray()
                        range.add(0)
                        range.add("10t")
                        w.add("invulnerable", range)
                    })
                })
            })
            defs.add("params", obj { params ->
                params.add("class", obj { p ->
                    p.addProperty("type", "enum")
                    val values = JsonArray()
                    values.add("none")
                    values.add("mage")
                    p.add("values", values)
                })
            })
        })
    }

    fun cameraLock(): JsonObject = obj {
        it.addProperty("action", "lock")
        it.add("target", xyz(105.5, 72.0, -38.25))
        it.addProperty("smooth", 0.3)
        it.addProperty("duration", 2.0)
        it.addProperty("sync", false)
    }

    private fun characters(count: Int): JsonObject {
        val array = JsonArray()
        repeat(count) { index ->
            array.add(obj {
                it.addProperty("character", (0xE000 + index).toChar().toString())
                it.addProperty("texture", "lantern:font/icons/icon_$index.png")
                it.addProperty("width", 9.0)
                it.addProperty("height", 9.0)
                it.addProperty("wide", 8.0)
                it.addProperty("offset-x", 0.0)
                it.addProperty("offset-y", if (index % 3 == 0) -1.5 else 0.0)
            })
        }
        return obj { it.add("characters", array) }
    }

    private fun keys(): JsonObject {
        val array = JsonArray()
        listOf("key.keyboard.r" to true, "key.keyboard.left.alt" to false, "ctrl+k" to true).forEach { (key, press) ->
            array.add(obj {
                it.addProperty("key", key)
                it.addProperty("press", press)
            })
        }
        return obj { it.add("keys", array) }
    }

    private fun itemIcons(): JsonObject {
        val array = JsonArray()
        repeat(5) { index ->
            array.add(obj {
                it.addProperty("data", 10001 + index)
                it.addProperty("identifier", "minecraft:paper")
                it.addProperty("texture", "item/icons/sword_$index")
                it.addProperty("type", if (index == 0) "handheld" else "generated")
            })
        }
        return obj { it.add("icons", array) }
    }

    private fun costumes(): JsonObject {
        val array = JsonArray()
        array.add(obj {
            it.addProperty("id", "player_default")
            it.addProperty("display-name", "§b默认外观")
            it.addProperty("geo", "geo/player/default.geo.json")
            it.addProperty("texture", "textures/player/default.png")
            it.addProperty("graph", "binding:costume:player_default")
            it.addProperty("host-driven", true)
            it.addProperty("scale", 1.0)
            it.add("offset", xyz(0.0, 0.0, 0.0))
            it.addProperty("slot", "full_body")
            it.addProperty("bone-sync", true)
            it.add("bone-mapping", obj { mapping ->
                mapping.addProperty("head", "head")
                mapping.addProperty("body", "body")
                mapping.addProperty("left_arm", "left_arm")
                mapping.addProperty("right_arm", "right_arm")
                mapping.addProperty("left_leg", "left_leg")
                mapping.addProperty("right_leg", "right_leg")
            })
        })
        return obj { it.add("costumes", array) }
    }

    private fun costumeAssignments(): JsonObject = obj {
        val assignments = JsonArray()
        assignments.add(obj { entry ->
            entry.addProperty("uuid", PLAYER)
            val costumes = JsonArray()
            costumes.add(obj { slot ->
                slot.addProperty("slot", "full_body")
                slot.addProperty("costume", "player_default")
            })
            entry.add("costumes", costumes)
        })
        it.add("assignments", assignments)
        val removals = JsonArray()
        removals.add(obj { removal ->
            removal.addProperty("uuid", ENTITY)
            removal.addProperty("slot", "head")
        })
        removals.add(obj { removal -> removal.addProperty("uuid", PLAYER) })
        it.add("removals", removals)
    }

    private fun blockModels(): JsonObject {
        val array = JsonArray()
        repeat(3) { index ->
            array.add(obj {
                it.addProperty("id", "table_$index")
                it.addProperty("custom_variation", index + 1)
                if (index > 0) it.addProperty("custom_model_data", 20000 + index)
                it.addProperty("geo", "geo/block/table.geo.json")
                it.addProperty("texture", "textures/block/table.png")
                it.addProperty("animation", "animations/block/table.animation.json")
                it.addProperty("scale", 1.0f)
                it.addProperty("idle_animation", "idle")
                it.addProperty("block_scale", 0.9f)
                it.addProperty("item_offset_x", 0.0f)
                it.addProperty("item_offset_y", 0.1f)
                it.addProperty("item_offset_z", 0.0f)
                it.addProperty("hardness", 1.5f)
                if (index == 2) it.addProperty("preferred_tool", "axe")
                if (index == 2) it.addProperty("break_sound", "minecraft:block.wood.break")
            })
        }
        return obj { it.add("blocks", array) }
    }

    private fun placeholder(): JsonObject = obj {
        it.addProperty("screen-id", "hud_main")
        it.add("values", obj { values ->
            values.addProperty("%player_name%", "Steve")
            values.addProperty("%vault_eco_balance%", "1,024.50")
        })
    }

    private fun chatChannels(): JsonObject {
        val channels = JsonArray()
        channels.add(obj {
            it.addProperty("id", "global")
            it.addProperty("display-name", "§a全服")
            val prefixes = JsonArray()
            prefixes.add("!")
            it.add("prefixes", prefixes)
            val filter = JsonArray()
            filter.add("[全服]")
            it.add("filter", filter)
            it.add("style", obj { style ->
                style.addProperty("active-color", "#55FF55")
                style.addProperty("width", 48)
            })
        })
        channels.add(obj {
            it.addProperty("id", "team")
            it.addProperty("display-name", "team")
            it.add("prefixes", JsonArray())
            it.add("filter", JsonArray())
        })
        return obj {
            it.add("channels", channels)
            it.add("style", obj { style ->
                style.add("window", obj { window ->
                    window.addProperty("offset-x", 4)
                    window.addProperty("background", "#80000000")
                    window.addProperty("line-spacing", 1.5)
                    window.addProperty("shadow", true)
                })
            })
        }
    }

    private fun cameraPath(): JsonObject = obj {
        it.addProperty("action", "path")
        it.addProperty("speed", 1.0)
        it.addProperty("loop", false)
        val frames = JsonArray()
        repeat(4) { index ->
            frames.add(obj { frame ->
                frame.addProperty("t", index * 20)
                frame.addProperty("x", 100.5 + index)
                frame.addProperty("y", 70.0)
                frame.addProperty("z", -40.25)
                frame.addProperty("yaw", 90.0f + index * 15)
                frame.addProperty("pitch", -10.5f)
                if (index == 2) frame.addProperty("fov", 60.0)
                frame.addProperty("interp", if (index == 3) "hold" else "smooth")
            })
        }
        it.add("keyframes", frames)
    }

    private fun worldImages(): JsonObject = obj {
        it.add("images", obj { images ->
            images.add("quest_marker", obj { template ->
                template.addProperty("texture", "lantern:textures/world/marker.png")
                template.addProperty("width", 1.0)
                template.addProperty("height", 1.0)
                template.addProperty("billboard", true)
                template.addProperty("animation", "bob")
            })
        })
        it.add("animations", obj { animations ->
            animations.add("bob", obj { animation ->
                animation.addProperty("duration", 40)
                animation.addProperty("loop", true)
                val keyframes = JsonArray()
                listOf(0 to 0.0, 20 to 0.25, 40 to 0.0).forEach { (t, v) ->
                    keyframes.add(obj { frame ->
                        frame.addProperty("t", t)
                        frame.addProperty("v", v)
                    })
                }
                animation.add("offset-y", keyframes)
            })
        })
    }

    private fun xyz(x: Double, y: Double, z: Double): JsonObject = obj {
        it.addProperty("x", x)
        it.addProperty("y", y)
        it.addProperty("z", z)
    }

    private inline fun obj(build: (JsonObject) -> Unit): JsonObject = JsonObject().also(build)
}
