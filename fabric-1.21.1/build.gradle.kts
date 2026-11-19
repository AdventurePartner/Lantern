import org.gradle.api.tasks.SourceSetContainer

plugins {
    kotlin("jvm")
    id("dev.architectury.loom")
    id("com.github.johnrengelman.shadow")
    id("maven-publish")
}

val minecraftVersion = "1.21.1"

val commonCoreOutput = project(":common-core")
    .extensions
    .getByType<SourceSetContainer>()["main"]
    .output

base {
    archivesName.set("${rootProject.property("archives_name")}-${project.version}-${minecraftVersion}-fabric")
}

kotlin {
    jvmToolchain(21)
}

loom {
    silentMojangMappingsLicense()
    runs {
        // 默认 client run 的任务是 runClient，会让根目录裸 ./gradlew runClient 匹配到本模块，
        // 改名后统一由根任务聚合启动 NeoForge 客户端。
        remove(named("client").get())
        create("fabricClient") { client() }
    }
}

sourceSets {
    main {
        java.setSrcDirs(
            listOf(
                rootProject.file("src/main/java"),
                rootProject.file("src/main/kotlin"),
                project.file("src/main/kotlin")
            )
        )
        resources.setSrcDirs(listOf(rootProject.file("src/main/resources")))
    }
}

dependencies {
    minecraft("net.minecraft:minecraft:$minecraftVersion")
    mappings(loom.officialMojangMappings())

    implementation(project(":common-core"))

    modImplementation("net.fabricmc:fabric-loader:${rootProject.property("fabric_loader_version")}")
    modImplementation("net.fabricmc.fabric-api:fabric-api:${rootProject.property("fabric_api_version")}")
    modImplementation("net.fabricmc:fabric-language-kotlin:1.12.3+kotlin.2.0.21")
    modImplementation("software.bernie.geckolib:geckolib-fabric-$minecraftVersion:${rootProject.property("geckolib_version")}")

    implementation("net.lingala.zip4j:zip4j:2.11.5")
    include("net.lingala.zip4j:zip4j:2.11.5")
    // 界面脚本引擎（uix/script）
    implementation("org.mozilla:rhino:1.9.2")
    include("org.mozilla:rhino:1.9.2")
}

tasks {
    withType<org.gradle.api.tasks.bundling.AbstractArchiveTask>().configureEach {
        archiveVersion.set("")
    }

    named<org.gradle.jvm.tasks.Jar>("jar") {
        from(commonCoreOutput)
    }

    processResources {
        inputs.property("version", project.version)
        inputs.property("minecraft_version", minecraftVersion)
        filesMatching("fabric.mod.json") {
            expand(
                "version" to project.version,
                "minecraft_version" to minecraftVersion
            )
        }
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}
