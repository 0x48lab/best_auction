import java.net.URI
import java.security.MessageDigest

plugins {
    kotlin("jvm") version "2.3.0"
    id("com.gradleup.shadow") version "8.3.9"
    id("xyz.jpenilla.run-paper") version "2.3.1"
}

group = "com.hacklab"
version = "1.3-SNAPSHOT"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/") {
        name = "papermc-repo"
    }
    maven("https://oss.sonatype.org/content/groups/public/") {
        name = "sonatype"
    }
    maven("https://jitpack.io")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.277-stable")
    compileOnly("com.github.MilkBowl:VaultAPI:1.7") {
        exclude(group = "org.bukkit", module = "bukkit")
    }
    implementation("org.jetbrains.kotlin:kotlin-stdlib-jdk8")
    implementation("org.jetbrains.exposed:exposed-core:0.44.1")
    implementation("org.jetbrains.exposed:exposed-dao:0.44.1")
    implementation("org.jetbrains.exposed:exposed-jdbc:0.44.1")
    implementation("org.jetbrains.exposed:exposed-java-time:0.44.1")
    implementation("org.xerial:sqlite-jdbc:3.44.1.0")
    implementation("com.mysql:mysql-connector-j:8.3.0")
    implementation("com.zaxxer:HikariCP:5.1.0")

    // Test
    testImplementation(kotlin("test"))
    // 26.3 互換テスト用（Material / イベントクラス / ItemStack を実体で検証する）
    testImplementation("io.papermc.paper:paper-api:26.3.build.277-stable")
    testImplementation("com.github.MilkBowl:VaultAPI:1.7") {
        exclude(group = "org.bukkit", module = "bukkit")
    }
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}

// run-paper 2.x が使う Paper ダウンロード API v2 は提供終了したため、サーバー jar は Fill API v3 から自前で取得する
val paperBuild = "26.3-277"
val paperSha256 = "7b1ede07ecd07adea3b6fa1f6438a4e05c9ad7884306f9f91529e702be66c425"
val paperJar = layout.projectDirectory.file("run/paper-$paperBuild.jar")

val downloadPaper by tasks.registering {
    description = "Download the Paper server jar used by runServer"
    outputs.file(paperJar)
    doLast {
        val target = paperJar.asFile
        if (target.exists()) return@doLast
        target.parentFile.mkdirs()
        val url = "https://fill-data.papermc.io/v1/objects/$paperSha256/paper-$paperBuild.jar"
        URI(url).toURL().openStream().use { input -> target.outputStream().use { input.copyTo(it) } }
        val actual = MessageDigest.getInstance("SHA-256")
            .digest(target.readBytes()).joinToString("") { "%02x".format(it) }
        if (actual != paperSha256) {
            target.delete()
            throw GradleException("Paper jar checksum mismatch: $actual")
        }
    }
}

tasks {
    runServer {
        dependsOn(downloadPaper)
        serverJar(paperJar.asFile)
        minecraftVersion("26.3")
        
        // Download and install dependency plugins
        downloadPlugins {
            // Vault - Economy API
            url("https://github.com/MilkBowl/Vault/releases/download/1.7.3/Vault.jar")
            
            // EssentialsX - Core plugin with economy support
            url("https://github.com/EssentialsX/Essentials/releases/download/2.21.1/EssentialsX-2.21.1.jar")
        }
    }
}

// Minecraft 26.3 サーバーは Java 25 必須
val targetJavaVersion = 25
kotlin {
    jvmToolchain(targetJavaVersion)
}

tasks.build {
    dependsOn("shadowJar")
}

tasks.processResources {
    val props = mapOf("version" to version)
    inputs.properties(props)
    filteringCharset = "UTF-8"
    filesMatching("plugin.yml") {
        expand(props)
    }
}
