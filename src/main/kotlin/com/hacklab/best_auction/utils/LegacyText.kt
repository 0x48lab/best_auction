package com.hacklab.best_auction.utils

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.meta.ItemMeta

/**
 * §カラーコード付き文字列と Adventure Component の橋渡し。
 *
 * Paper では String 版の表示名・説明文・インベントリタイトル API が非推奨のため、
 * プラグイン内部は従来どおり §付き文字列で組み立て、API との境界だけ Component に変換する。
 */
object LegacyText {

    // 旧 getDisplayName と同じく 16 進カラーを §x§r§r§g§g§b§b 形式で保つ（プレイヤーが付けた色付きの名前を丸めない）
    private val legacy = LegacyComponentSerializer.builder()
        .character(LegacyComponentSerializer.SECTION_CHAR)
        .hexColors()
        .useUnusualXRepeatedCharacterHexFormat()
        .build()
    private val plain = PlainTextComponentSerializer.plainText()

    /** §付き文字列 → Component（GUI タイトル・チャット用。装飾はそのまま） */
    fun toComponent(text: String): Component = legacy.deserialize(text)

    /**
     * アイテムの表示名・説明文用。
     * 旧 setDisplayName / setLore は斜体を打ち消していたので、同じ見た目になるよう
     * 斜体が明示されていない部分は斜体なしにする。
     */
    fun toItemComponent(text: String): Component =
        legacy.deserialize(text).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)

    /** Component → §付き文字列（旧 getDisplayName / getTitle と同じ形式） */
    fun toLegacy(component: Component?): String = component?.let { legacy.serialize(it) } ?: ""

    /** Component → 装飾なしの文字列（チャット入力の解析用） */
    fun toPlain(component: Component?): String = component?.let { plain.serialize(it) } ?: ""
}

/** 旧 ItemMeta#getDisplayName / setDisplayName 相当（null で表示名を消す） */
var ItemMeta.legacyDisplayName: String?
    get() = if (hasDisplayName()) LegacyText.toLegacy(displayName()) else null
    set(value) = displayName(value?.let { LegacyText.toItemComponent(it) })

/** 旧 ItemMeta#getLore / setLore 相当 */
var ItemMeta.legacyLore: List<String>?
    get() = lore()?.map { LegacyText.toLegacy(it) }
    set(value) = lore(value?.map { LegacyText.toItemComponent(it) })

/** 旧 InventoryView#getTitle 相当 */
val InventoryView.legacyTitle: String
    get() = LegacyText.toLegacy(title())

/** 旧 Bukkit#createInventory(InventoryHolder, Int, String) 相当 */
fun createLegacyInventory(holder: InventoryHolder?, size: Int, title: String): Inventory =
    Bukkit.createInventory(holder, size, LegacyText.toComponent(title))
