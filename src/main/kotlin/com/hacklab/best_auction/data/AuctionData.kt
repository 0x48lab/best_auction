package com.hacklab.best_auction.data

import org.bukkit.inventory.ItemStack
import java.time.LocalDateTime
import java.util.*

data class AuctionItem(
    val id: Int,
    val sellerUuid: UUID,
    val sellerName: String,
    val itemStack: ItemStack,
    val startPrice: Long,
    val buyoutPrice: Long?,
    val currentPrice: Long,
    val category: String,
    val listingFee: Long,
    val createdAt: LocalDateTime,
    val expiresAt: LocalDateTime,
    val isActive: Boolean = true,
    val isSold: Boolean = false,
    val quantity: Int = 1,
    val playerBidAmount: Long? = null // For tracking player's bid amount when viewing their bids
)

data class Bid(
    val id: Int,
    val auctionItemId: Int,
    val bidderUuid: UUID,
    val bidderName: String,
    val bidAmount: Long,
    val createdAt: LocalDateTime
)

data class MailItem(
    val id: Int,
    val playerUuid: UUID,
    val playerName: String,
    val itemStack: ItemStack,
    val reason: String,
    val createdAt: LocalDateTime,
    val isCollected: Boolean = false
)

data class PlayerSetting(
    val id: Int,
    val playerUuid: UUID,
    val setting: String,
    val value: String,
    val updatedAt: LocalDateTime
)

enum class AuctionCategory(val displayName: String, val material: org.bukkit.Material) {
    ALL("All", org.bukkit.Material.CHEST),
    BLOCKS("Blocks", org.bukkit.Material.STONE),
    FOOD("Food", org.bukkit.Material.APPLE),
    WEAPONS_EQUIPMENT("Weapons & Equipment", org.bukkit.Material.DIAMOND_SWORD),
    ENCHANTMENTS("Enchantments", org.bukkit.Material.ENCHANTED_BOOK),
    OTHERS("Others", org.bukkit.Material.LAVA_BUCKET);

    companion object {
        // Legacy category name mapping for backward compatibility with existing DB data
        private val legacyCategoryMap = mapOf(
            "BUILDING_BLOCKS" to BLOCKS,
            "DECORATIONS" to BLOCKS,
            "FOOD" to FOOD,
            "COMBAT" to WEAPONS_EQUIPMENT,
            "TOOLS" to WEAPONS_EQUIPMENT,
            "ENCHANTED_BOOKS" to ENCHANTMENTS,
            "REDSTONE" to OTHERS,
            "TRANSPORTATION" to OTHERS,
            "BREWING" to OTHERS,
            "MISCELLANEOUS" to OTHERS
        )

        // DB category names that map to each new category (for query filtering)
        val categoryDbNames = mapOf(
            BLOCKS to listOf("BLOCKS", "BUILDING_BLOCKS", "DECORATIONS"),
            FOOD to listOf("FOOD"),
            WEAPONS_EQUIPMENT to listOf("WEAPONS_EQUIPMENT", "COMBAT", "TOOLS"),
            ENCHANTMENTS to listOf("ENCHANTMENTS", "ENCHANTED_BOOKS"),
            OTHERS to listOf("OTHERS", "REDSTONE", "TRANSPORTATION", "BREWING", "MISCELLANEOUS")
        )

        fun fromLegacyName(name: String): AuctionCategory {
            // First try direct match with new category names
            return try {
                valueOf(name)
            } catch (e: IllegalArgumentException) {
                // Fall back to legacy mapping
                legacyCategoryMap[name] ?: OTHERS
            }
        }

        fun fromItemStack(itemStack: ItemStack, plugin: com.hacklab.best_auction.Main): AuctionCategory {
            val material = itemStack.type
            val enchanted = material == org.bukkit.Material.ENCHANTED_BOOK || itemStack.itemMeta?.hasEnchants() == true
            return classify(material.name, enchanted = enchanted, edible = material.isEdible, block = material.isBlock)
        }

        // ===== 分類ルール（Material の名前で判定。サーバーなしでテストできるよう純粋関数にしている） =====

        /** 武器・防具・乗り物/ペット用の装備 */
        private val equipmentSuffixes = listOf(
            "_SWORD", "_SPEAR", "_AXE",                                 // 近接武器（SPEAR は 1.21.11 追加）
            "_HELMET", "_CHESTPLATE", "_LEGGINGS", "_BOOTS",           // 防具
            "_HORSE_ARMOR", "_NAUTILUS_ARMOR", "_HARNESS",             // 動物用の装備（ノーチラスの鎧・ハーネスは 1.21.6 以降）
        )
        private val equipmentNames = setOf(
            "BOW", "CROSSBOW", "TRIDENT", "MACE", "SHIELD", "ARROW", "SPECTRAL_ARROW", "TIPPED_ARROW",
            "ELYTRA", "WOLF_ARMOR", "SADDLE",
        )

        /** 道具 */
        private val toolSuffixes = listOf("_PICKAXE", "_SHOVEL", "_HOE")
        private val toolNames = setOf(
            "FISHING_ROD", "FLINT_AND_STEEL", "SHEARS", "COMPASS", "RECOVERY_COMPASS", "CLOCK", "LEAD", "NAME_TAG",
            "BRUSH", "SPYGLASS", "CARROT_ON_A_STICK", "WARPED_FUNGUS_ON_A_STICK",
        )

        /** ブロック扱いにする装飾品（設置できるがブロックでないものを含む） */
        private val decorationSuffixes = listOf("_DYE", "_BANNER", "_CARPET", "_BED", "_SAPLING", "_LEAVES")
        private val decorationParts = listOf("_HEAD", "_SKULL", "FLOWER")
        private val decorationNames = setOf(
            "CRAFTING_TABLE", "FURNACE", "ANVIL", "ENCHANTING_TABLE", "SMOKER", "BLAST_FURNACE", "CARTOGRAPHY_TABLE",
            "FLETCHING_TABLE", "GRINDSTONE", "LOOM", "SMITHING_TABLE", "STONECUTTER", "ITEM_FRAME", "PAINTING",
            "ARMOR_STAND", "FLOWER_POT", "CANDLE", "LANTERN", "SOUL_LANTERN",
        )

        fun isEquipmentName(name: String): Boolean =
            name in equipmentNames || equipmentSuffixes.any { name.endsWith(it) } ||
                name in toolNames || toolSuffixes.any { name.endsWith(it) }

        /**
         * カテゴリ判定の本体。
         * @param materialName Material の名前
         * @param enchanted エンチャントの本、またはエンチャント付き
         * @param edible Material#isEdible
         * @param block Material#isBlock
         */
        fun classify(materialName: String, enchanted: Boolean, edible: Boolean, block: Boolean): AuctionCategory = when {
            // 1. エンチャント（最優先）
            enchanted -> ENCHANTMENTS
            // 2. 食べ物
            edible -> FOOD
            // 3. 武器・装備・道具
            isEquipmentName(materialName) -> WEAPONS_EQUIPMENT
            // 4. ブロック・装飾
            materialName in decorationNames || decorationSuffixes.any { materialName.endsWith(it) } ||
                decorationParts.any { materialName.contains(it) } -> BLOCKS
            block -> BLOCKS
            // 5. その他
            else -> OTHERS
        }
    }
}