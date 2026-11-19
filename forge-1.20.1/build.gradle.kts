import org.gradle.api.tasks.SourceSetContainer
import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    kotlin("jvm")
    id("dev.architectury.loom")
    id("com.github.johnrengelman.shadow")
    id("maven-publish")
}

val minecraftVersion = "1.20.1"
val forgeVersion = rootProject.property("forge_1201_version").toString()
val geckolibDependency =
    "software.bernie.geckolib:geckolib-forge-$minecraftVersion:${rootProject.property("geckolib_1201_version")}"

val commonCoreOutput = project(":common-core")
    .extensions
    .getByType<SourceSetContainer>()["main"]
    .output

base {
    archivesName.set("${rootProject.property("archives_name")}-${project.version}-${minecraftVersion}-forge")
}

kotlin {
    jvmToolchain(17)
}

loom {
    silentMojangMappingsLicense()
    forge {
        mixinConfig("lantern-forge-1201.mixins.json")
    }
    runs {
        // 默认 client run 的任务是 runClient，会让根目录裸 ./gradlew runClient 匹配到本模块，
        // 改名后统一由根任务聚合启动 NeoForge 客户端。
        remove(named("client").get())
        create("forge1201Client") { client() }
    }
    // common-core 与共享源码同在 org.lantern.internal.chat 包下，dev 运行时必须并进同一个 mod 模块，
    // 否则 common-core 落在 mod 模块看不到的层里（NoClassDefFoundError）。
    // 只能并进 Loom 自带的 "main" 组：另建一个组会让同一批目录进两个模块
    mods {
        named("main") {
            sourceSet("main", project(":common-core"))
        }
    }
}

val shade by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

sourceSets {
    main {
        java.setSrcDirs(
            listOf(
                rootProject.file("src/main/java"),
                rootProject.file("src/main/kotlin"),
                project.file("src/main/java"),
                project.file("src/main/kotlin")
            )
        )
        java.exclude(
            "org/lantern/LanternFabric.kt",
            "org/lantern/internal/listen/FabricClientListener.kt",
            "org/lantern/internal/network/PacketNetwork.kt",
            "org/lantern/internal/network/packet/**",
            "org/lantern/item/plugin/LanternModelPlugin.kt",
            "org/lantern/item/model/LanternBakedModel.kt",
            "org/lantern/internal/mixin/item/ItemRendererMixin.java",
            "org/lantern/internal/mixin/costume/ItemInHandRendererMixin.java",
            "org/lantern/internal/mixin/block/BlockItemMixin.java",
            "org/lantern/internal/mixin/block/BarrelBlockMixin.java",
            "org/lantern/internal/mixin/hud/GuiHudRenderMixin.java",
            "org/lantern/internal/mixin/hud/GuiVanillaHudMixin.java",
            "org/lantern/internal/mixin/model/ModelBakeryMixin.java",
            "org/lantern/internal/mixin/font/StringRenderOutputMixin.java",
            "org/lantern/internal/mixin/renderer/EntityRendererMixin.java",
            "org/lantern/internal/mixin/resource/FallbackResourceManagerMixin.java",
            // 1.20.1 没有 FolderPackDetector，由 FolderRepositorySource1201Mixin 顶替
            "org/lantern/internal/mixin/resource/FolderPackDetectorMixin.java",
            "org/lantern/internal/mixin/accessor/ChatComponentAccessor.java",
            "org/lantern/internal/mixin/chat/ChatComponentMixin.java",
            "org/lantern/internal/mixin/uix/ContainerBackgroundRenderMixin.java",
            // move/getMaxZoom 在 1.20.1 收 double，由 Camera1201Mixin 顶替
            "org/lantern/internal/mixin/camera/CameraMixin.java",
            // turnPlayer 在 1.20.1 无参且自己清零累计位移，由 MouseHandler1201Mixin 顶替
            "org/lantern/internal/mixin/input/MouseHandlerMixin.java",
            "org/lantern/internal/pack/LanternVirtualPackResources.java",
            "org/lantern/costume/entity/CostumeAnimatable.kt",
            "org/lantern/model/block/LanternBlockEntity.kt",
            "org/lantern/model/entity/GenericReplacedEntity.kt",
            // GeckoLib 4.x 旧接口（逐轴 setter、mclib molang）的副本顶替
            "org/lantern/model/geo/GenericGeoModel.kt",
            "org/lantern/model/geo/IsolatedBones.kt",
            "org/lantern/costume/geo/CostumeGeoModel.kt",
            "org/lantern/animation/GeckoLibMolang.kt",
            "org/lantern/model/renderer/GenericGeoRenderer.kt",
            "org/lantern/model/block/LanternBlockRenderer.kt",
            "org/lantern/costume/renderer/CostumeRenderer.kt",
            "org/lantern/costume/renderer/CostumeItemRenderer.kt",
            "org/lantern/uix/canvas/impl/GuiCanvas.kt",
            "org/lantern/ui/mixed/impl/PlayerInventoryMixed.kt",
            // 1.21.x 顶点提交链（addVertex/setColor/setUv/setLight）在 1.20.1 不存在，
            // 渲染器由本模块同 FQN 副本顶替
            "org/lantern/worldimage/WorldImageRenderer.kt",
            "org/lantern/internal/icon/IconVertexEmitter.kt"
        )
        resources.setSrcDirs(listOf(project.file("src/main/resources")))
    }
}

dependencies {
    minecraft("net.minecraft:minecraft:$minecraftVersion")
    mappings(loom.officialMojangMappings())
    forge("net.minecraftforge:forge:$minecraftVersion-$forgeVersion")

    // 运行时用 common-core 的 classes 目录而非 jar：只有目录能被 MOD_CLASSES 并进 lantern 模块
    compileOnly(project(":common-core"))
    runtimeOnly(commonCoreOutput)
    implementation(kotlin("stdlib"))

    modImplementation(geckolibDependency)
    shade(geckolibDependency)
    shade("com.eliotlash.mclib:mclib:20")
    // 发布 jar 里 mclib 随 GeckoLib 一起 shade；dev 运行时 GeckoLib 是独立 mod，mclib 得单独上类路径。
    // GeckoLibMolang 直接用到 MolangParser / LazyVariable，编译期也要看到它们的 mclib 父类
    compileOnly("com.eliotlash.mclib:mclib:20")
    forgeRuntimeLibrary("com.eliotlash.mclib:mclib:20")
    implementation("net.lingala.zip4j:zip4j:2.11.5")
    forgeRuntimeLibrary(kotlin("stdlib"))
    forgeRuntimeLibrary("net.lingala.zip4j:zip4j:2.11.5")
    include(kotlin("stdlib"))
    include("net.lingala.zip4j:zip4j:2.11.5")
    // 界面脚本引擎（uix/script）
    implementation("org.mozilla:rhino:1.9.2")
    forgeRuntimeLibrary("org.mozilla:rhino:1.9.2")
    include("org.mozilla:rhino:1.9.2")
}

tasks {
    withType<org.gradle.api.tasks.bundling.AbstractArchiveTask>().configureEach {
        archiveVersion.set("")
    }

    // software/bernie/geckolib 下的 typealias 只在编译期展开，Kotlin 却仍为每个文件生成空的 *Kt 门面类，
    // 落在 GeckoLib 自己的包里；dev 运行时 GeckoLib 是独立模块，会报拆分包。门面类运行期无人引用
    named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileKotlin") {
        doLast {
            destinationDirectory.get().asFile.resolve("software/bernie/geckolib").deleteRecursively()
        }
    }

    named<ShadowJar>("shadowJar") {
        configurations = listOf(shade)
        archiveClassifier.set("dev-shadow")
        relocate("software.bernie.geckolib", "org.lantern.shadow.geckolib")
        relocate("com.eliotlash.mclib", "org.lantern.shadow.mclib")
        exclude("geckolib.mixins.json")
        exclude("geckolib.refmap.json")
        exclude("software/bernie/geckolib/mixin/**")
        exclude("software/bernie/example/**")
        exclude("assets/geckolib/**")
        exclude("META-INF/jarjar/**")
        // common-core 不在 shade 配置中，需显式注入到 shadowJar，否则 remapJar 产物会缺少其 class。
        from(commonCoreOutput)
    }

    named("remapJar") {
        dependsOn(named("shadowJar"))
        val shadowJar = named<ShadowJar>("shadowJar")
        this as net.fabricmc.loom.task.RemapJarTask
        inputFile.set(shadowJar.flatMap { it.archiveFile })
    }

    processResources {
        inputs.property("version", project.version)
        inputs.property("minecraft_version", minecraftVersion)
        from(rootProject.file("src/main/resources")) {
            exclude("fabric.mod.json", "lantern.mixins.json", "pack.mcmeta")
        }
        filesMatching("META-INF/mods.toml") {
            expand(
                "version" to project.version,
                "minecraft_version" to minecraftVersion,
                "forge_version" to forgeVersion
            )
        }
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}
