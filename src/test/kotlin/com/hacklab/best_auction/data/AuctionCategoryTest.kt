package com.hacklab.best_auction.data

import org.bukkit.Material
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * 出品カテゴリの自動判定。
 * isEdible / isBlock はサーバーのレジストリが必要なので、判定本体（classify）に特性を渡して検証する。
 */
class AuctionCategoryTest {

    private fun classifyItem(name: String) = AuctionCategory.classify(name, enchanted = false, edible = false, block = false)

    private val itemMaterials = Material.entries.filter { !it.isLegacy }.map { it.name }

    // ========== 1.21.5 〜 26.3 で追加された装備 ==========

    @ParameterizedTest
    @ValueSource(strings = [
        "MACE",
        "WOODEN_SPEAR", "STONE_SPEAR", "COPPER_SPEAR", "IRON_SPEAR", "GOLDEN_SPEAR", "DIAMOND_SPEAR", "NETHERITE_SPEAR",
        "COPPER_SWORD", "COPPER_AXE", "COPPER_HELMET", "COPPER_CHESTPLATE", "COPPER_LEGGINGS", "COPPER_BOOTS",
        "COPPER_HORSE_ARMOR", "COPPER_NAUTILUS_ARMOR", "DIAMOND_NAUTILUS_ARMOR", "NETHERITE_NAUTILUS_ARMOR",
        "WOLF_ARMOR", "WHITE_HARNESS", "BLACK_HARNESS", "ELYTRA", "SADDLE", "TURTLE_HELMET",
    ])
    fun `新しい武器・防具・動物用装備は武器・装備カテゴリ`(name: String) {
        assertTrue(Material.getMaterial(name) != null, "$name が 26.3 に存在しない")
        assertEquals(AuctionCategory.WEAPONS_EQUIPMENT, classifyItem(name))
    }

    @ParameterizedTest
    @ValueSource(strings = ["COPPER_PICKAXE", "COPPER_SHOVEL", "COPPER_HOE", "BRUSH", "SPYGLASS", "RECOVERY_COMPASS"])
    fun `道具は武器・装備カテゴリ`(name: String) {
        assertTrue(Material.getMaterial(name) != null, "$name が 26.3 に存在しない")
        assertEquals(AuctionCategory.WEAPONS_EQUIPMENT, classifyItem(name))
    }

    @Test
    fun `すべての色のハーネスと全素材の武器防具が漏れなく装備扱い`() {
        val expected = itemMaterials.filter { n ->
            listOf("_SWORD", "_SPEAR", "_HELMET", "_CHESTPLATE", "_LEGGINGS", "_BOOTS", "_HARNESS",
                "_HORSE_ARMOR", "_NAUTILUS_ARMOR", "_PICKAXE", "_SHOVEL", "_HOE").any { n.endsWith(it) }
        }
        assertTrue(expected.size > 60, "対象が少なすぎる: ${expected.size}")
        val missed = expected.filter { classifyItem(it) != AuctionCategory.WEAPONS_EQUIPMENT }
        assertTrue(missed.isEmpty(), "装備扱いにならない: $missed")
    }

    @Test
    fun `装備判定の名前ルールが装備でないものを拾わない`() {
        // 名前の接尾辞ルールで誤って武器になる非装備アイテムがないか（26.3 の全 Material で確認）
        val notEquipment = setOf<String>()
        val equipment = itemMaterials.filter { AuctionCategory.isEquipmentName(it) }
        val suspicious = equipment.filter { n ->
            n.endsWith("_SMITHING_TEMPLATE") || n.endsWith("_SPAWN_EGG") || n.contains("WALL_") || n in notEquipment
        }
        assertTrue(suspicious.isEmpty(), "装備と誤判定: $suspicious")
    }

    // ========== 26.3 で追加されたアイテム ==========

    /** 1.21.11 と 26.3 の paper-api の enum 差分（skills プラグインの Mc263NewContentTest と同じ一覧） */
    private val nonBlockItemsAddedIn263 = listOf(
        "ABANDONED_CAMP_MAP", "WOODLAND_MANSION_MAP", "MUSIC_DISC_BOUNCE", "POPLAR_BOAT", "POPLAR_CHEST_BOAT",
        "SULFUR_CUBE_BUCKET", "SULFUR_CUBE_SPAWN_EGG",
    )
    private val blocksAddedIn263 = listOf(
        "CINNABAR", "CINNABAR_BRICKS", "SULFUR", "POLISHED_SULFUR", "POPLAR_PLANKS", "POPLAR_LOG", "POPLAR_SHELF",
        "WHITE_CUSHION", "WHITE_WOOL_SLAB", "WHITE_CONCRETE_STAIRS", "SHELF_MUSHROOM", "RED_SHRUB", "GOLDEN_DANDELION",
    )

    @Test
    fun `26_3 の追加アイテムが存在し、武器・装備と誤判定されない`() {
        (nonBlockItemsAddedIn263 + blocksAddedIn263 + "STRAW_BED" + "POPLAR_SAPLING" + "RED_POPLAR_LEAVES").forEach { name ->
            assertTrue(Material.getMaterial(name) != null, "$name が 26.3 に存在しない")
            assertTrue(!AuctionCategory.isEquipmentName(name), "$name が装備と誤判定")
        }
    }

    @Test
    fun `26_3 の追加ブロックはブロック、それ以外はその他`() {
        blocksAddedIn263.forEach {
            assertEquals(AuctionCategory.BLOCKS, AuctionCategory.classify(it, enchanted = false, edible = false, block = true), it)
        }
        nonBlockItemsAddedIn263.forEach { assertEquals(AuctionCategory.OTHERS, classifyItem(it), it) }
        // ベッド・苗木・葉はブロック判定が取れなくても装飾としてブロック
        listOf("STRAW_BED", "POPLAR_SAPLING", "RED_POPLAR_LEAVES").forEach {
            assertEquals(AuctionCategory.BLOCKS, classifyItem(it), it)
        }
    }

    // ========== 判定の優先順位 ==========

    @Test
    fun `エンチャントは食べ物・装備より優先`() {
        assertEquals(AuctionCategory.ENCHANTMENTS, AuctionCategory.classify("DIAMOND_SWORD", enchanted = true, edible = false, block = false))
        assertEquals(AuctionCategory.ENCHANTMENTS, AuctionCategory.classify("ENCHANTED_GOLDEN_APPLE", enchanted = true, edible = true, block = false))
    }

    @Test
    fun `食べ物は装備・ブロックより優先`() {
        assertEquals(AuctionCategory.FOOD, AuctionCategory.classify("CAKE", enchanted = false, edible = true, block = true))
        assertEquals(AuctionCategory.FOOD, AuctionCategory.classify("APPLE", enchanted = false, edible = true, block = false))
    }

    @Test
    fun `カテゴリのアイコン素材が存在する`() {
        AuctionCategory.entries.forEach { assertTrue(!it.material.isLegacy, "${it.name}: ${it.material}") }
    }

    @Test
    fun `旧カテゴリ名を新カテゴリに読み替えられる`() {
        assertEquals(AuctionCategory.WEAPONS_EQUIPMENT, AuctionCategory.fromLegacyName("COMBAT"))
        assertEquals(AuctionCategory.BLOCKS, AuctionCategory.fromLegacyName("DECORATIONS"))
        assertEquals(AuctionCategory.OTHERS, AuctionCategory.fromLegacyName("UNKNOWN_CATEGORY"))
        AuctionCategory.categoryDbNames.forEach { (category, names) ->
            names.forEach { assertEquals(category, AuctionCategory.fromLegacyName(it), it) }
        }
    }
}
