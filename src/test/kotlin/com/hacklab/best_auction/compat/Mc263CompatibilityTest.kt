package com.hacklab.best_auction.compat

import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.io.InputStreamReader

/**
 * Minecraft 26.3（Paper 26.3）移行の回帰テスト
 *
 * コンパイルでは検出できない「実行時に初めて壊れる」箇所を検出する。
 */
class Mc263CompatibilityTest {

    private val mainClassesDir: File =
        File(javaClass.protectionDomain.codeSource.location.toURI())
            .resolve("../../../classes/kotlin/main").normalize()

    private fun mainClasses(): List<Class<*>> {
        assertTrue(mainClassesDir.isDirectory, "main classes not found: $mainClassesDir")
        return mainClassesDir.walkTopDown().filter { it.extension == "class" }.mapNotNull { file ->
            val name = file.relativeTo(mainClassesDir).path.removeSuffix(".class").replace(File.separatorChar, '.')
            runCatching { Class.forName(name, false, javaClass.classLoader) }.getOrNull()
        }.toList()
    }

    /** Bukkit の SimplePluginManager#getRegistrationClass と同じ規則で HandlerList を探す */
    private fun hasRegistrationClass(eventClass: Class<*>): Boolean {
        var clazz: Class<*>? = eventClass
        while (clazz != null && clazz != Event::class.java && Event::class.java.isAssignableFrom(clazz)) {
            if (clazz.declaredMethods.any { it.name == "getHandlerList" && it.parameterCount == 0 }) return true
            clazz = clazz.superclass
        }
        return false
    }

    @Test
    fun `すべての EventHandler のイベントに HandlerList がある`() {
        val problems = mutableListOf<String>()
        var handlerCount = 0
        mainClasses().forEach { clazz ->
            val methods = runCatching { clazz.declaredMethods }.getOrElse {
                problems += "${clazz.name}: メソッドを解決できない ($it)"
                return@forEach
            }
            methods.filter { it.isAnnotationPresent(EventHandler::class.java) }.forEach { method ->
                handlerCount++
                val eventType = method.parameterTypes.singleOrNull()
                when {
                    eventType == null || !Event::class.java.isAssignableFrom(eventType) ->
                        problems += "${clazz.name}#${method.name}: 引数がイベントではない"
                    !hasRegistrationClass(eventType) ->
                        problems += "${clazz.name}#${method.name}: ${eventType.name} に HandlerList がない"
                }
            }
        }
        assertTrue(handlerCount > 0, "EventHandler が1つも見つからない")
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun `チャット入力は Paper の AsyncChatEvent で受けている`() {
        // 旧 AsyncPlayerChatEvent は非推奨。入札額・検索語の入力が届かなくなるのを防ぐ
        val chatHandlers = mainClasses().flatMap { clazz ->
            clazz.declaredMethods.filter { it.isAnnotationPresent(EventHandler::class.java) }
                .map { clazz.simpleName to it.parameterTypes.single() }
        }.filter { (_, type) -> type.simpleName.contains("Chat") }
        assertEquals(setOf("BidHandler", "SearchHandler"), chatHandlers.map { it.first }.toSet())
        chatHandlers.forEach { (owner, type) ->
            assertEquals(io.papermc.paper.event.player.AsyncChatEvent::class.java, type, "$owner のチャットイベント")
        }
    }

    // ========== plugin.yml ==========

    private fun yaml(name: String): YamlConfiguration {
        val stream = javaClass.classLoader.getResourceAsStream(name) ?: error("$name not found")
        return InputStreamReader(stream, Charsets.UTF_8).use { YamlConfiguration.loadConfiguration(it) }
    }

    @Test
    fun `plugin_yml の main クラスが存在する`() {
        val main = yaml("plugin.yml").getString("main")!!
        Class.forName(main, false, javaClass.classLoader)
    }

    @Test
    fun `plugin_yml の api-version が 26_3 サーバーで読める形式`() {
        // 26.x の api-version は "26.x" 形式。1.21 のままでも読めるが、それより古いと互換モードになる
        val apiVersion = yaml("plugin.yml").getString("api-version")!!
        assertTrue(apiVersion == "1.21" || apiVersion.startsWith("26."), "api-version: $apiVersion")
    }
}
