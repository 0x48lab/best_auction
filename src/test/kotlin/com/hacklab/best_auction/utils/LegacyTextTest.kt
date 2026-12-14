package com.hacklab.best_auction.utils

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * String 版 API（非推奨）から Component 版への置き換えで、GUI の判定や見た目が変わらないことを確認する。
 * GUI のクリック処理はタイトル文字列で画面を判定しているので、往復で文字列が変わると全画面が反応しなくなる。
 */
class LegacyTextTest {

    @ParameterizedTest
    @ValueSource(strings = [
        "§6オークションハウス", "§6Auction House", "§6検索結果: ダイヤ", "§6Search Results: diamond sword",
        "言語設定", "Language Settings", "§6取引履歴", "",
    ])
    fun `GUI タイトルは Component にしても同じ文字列に戻る`(title: String) {
        assertEquals(title, LegacyText.toLegacy(LegacyText.toComponent(title)))
    }

    @Test
    fun `アイテム名は斜体なしになる（旧 setDisplayName と同じ見た目）`() {
        val c = LegacyText.toItemComponent("§e出品中のアイテム")
        assertEquals(TextDecoration.State.FALSE, c.decoration(TextDecoration.ITALIC))
        assertEquals(NamedTextColor.YELLOW, (c.children().firstOrNull() ?: c).color() ?: c.color())
        assertEquals("出品中のアイテム", LegacyText.toPlain(c))
    }

    @Test
    fun `アイテム名の文字列表現は往復しても変わらない`() {
        listOf("§e出品中", "§6§lレア", "§7説明文 §a1,000 gil").forEach {
            assertEquals(it, LegacyText.toLegacy(LegacyText.toItemComponent(it)), it)
        }
    }

    @Test
    fun `明示した斜体は残る`() {
        val c = LegacyText.toItemComponent("§o斜体")
        assertEquals("斜体", LegacyText.toPlain(c))
        assertEquals("§o斜体", LegacyText.toLegacy(c))
    }

    @Test
    fun `チャット入力は装飾を除いた文字列で受け取る`() {
        val message = Component.text("1.5k").color(NamedTextColor.WHITE)
        assertEquals("1.5k", LegacyText.toPlain(message))
        assertEquals("", LegacyText.toPlain(null))
        assertEquals("", LegacyText.toLegacy(null))
    }

    @Test
    fun `16 進カラーの名前は丸められずに残る`() {
        val c = Component.text("虹色の剣").color(net.kyori.adventure.text.format.TextColor.color(0x12ABEF))
        val legacy = LegacyText.toLegacy(c)
        assertEquals("§x§1§2§a§b§e§f虹色の剣", legacy)
        assertEquals(legacy, LegacyText.toLegacy(LegacyText.toComponent(legacy)))
    }
}
