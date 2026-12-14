package com.hacklab.best_auction.utils

import org.bukkit.configuration.file.YamlConfiguration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.InputStreamReader
import java.util.Locale

class LangManagerTest {

    @Test
    fun `クライアントのロケールから言語を決める（Player#locale 移行）`() {
        assertEquals("ja", LangManager.languageForLocale(Locale.JAPAN, "en"))
        assertEquals("ja", LangManager.languageForLocale(Locale.forLanguageTag("ja"), "en"))
        assertEquals("en", LangManager.languageForLocale(Locale.US, "ja"))
        assertEquals("en", LangManager.languageForLocale(Locale.UK, "ja"))
        assertEquals("ja", LangManager.languageForLocale(Locale.GERMANY, "ja"))
        assertEquals("en", LangManager.languageForLocale(Locale.KOREA, "en"))
    }

    private fun lang(name: String): YamlConfiguration {
        val stream = javaClass.classLoader.getResourceAsStream("lang/$name.yml") ?: error("lang/$name.yml not found")
        return InputStreamReader(stream, Charsets.UTF_8).use { YamlConfiguration.loadConfiguration(it) }
    }

    private fun leafKeys(config: YamlConfiguration) = config.getKeys(true).filter { !config.isConfigurationSection(it) }.toSet()

    @Test
    fun `en と ja の言語ファイルが同じキーを持つ`() {
        val en = leafKeys(lang("en"))
        val ja = leafKeys(lang("ja"))
        assertTrue((en - ja).isEmpty(), "ja に足りないキー: ${en - ja}")
        assertTrue((ja - en).isEmpty(), "en に足りないキー: ${ja - en}")
    }

    @Test
    fun `今回追加したメッセージが両言語にある`() {
        listOf("ui.search_cancelled", "auction.serialization_failed", "auction.sale_item_lost", "auction.sale_item_lost_seller")
            .forEach { key ->
                listOf("en", "ja").forEach { assertTrue(!lang(it).getString(key).isNullOrBlank(), "$it: $key") }
            }
    }
}
