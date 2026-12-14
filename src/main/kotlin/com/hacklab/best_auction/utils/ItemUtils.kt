package com.hacklab.best_auction.utils

import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.Damageable
import java.io.ByteArrayInputStream
import java.util.*

object ItemUtils {

    private val logger = java.util.logging.Logger.getLogger("BestAuction-ItemUtils")

    /**
     * DB に保存するアイテムデータの形式。
     *
     * - [NBT]: `nbt:` + Base64(ItemStack#serializeAsBytes)。Paper 推奨の形式で、
     *   データバージョン付きの NBT なのでサーバー更新時に DataFixer で自動変換される。新規保存はすべてこれ。
     * - [LEGACY_JAVA]: Base64(BukkitObjectOutputStream)。1.21.4 以前の版で保存した既存データの読み込み専用。
     *   API が非推奨のため書き込みには使わない。
     */
    enum class ItemDataFormat { NBT, LEGACY_JAVA, BLANK }

    /** Base64 は ':' を含まないので、接頭辞で旧形式と確実に区別できる */
    const val NBT_PREFIX = "nbt:"

    fun detectFormat(data: String): ItemDataFormat = when {
        data.isBlank() -> ItemDataFormat.BLANK
        data.startsWith(NBT_PREFIX) -> ItemDataFormat.NBT
        else -> ItemDataFormat.LEGACY_JAVA
    }

    // サーバー（Bukkit.getUnsafe）が必要な処理。テストでは差し替える
    internal var nbtEncoder: (ItemStack) -> ByteArray = { it.serializeAsBytes() }
    internal var nbtDecoder: (ByteArray) -> ItemStack = { ItemStack.deserializeBytes(it) }
    internal var legacyDecoder: (ByteArray) -> ItemStack = ::decodeLegacyJava

    fun serializeItemStack(item: ItemStack): String {
        return try {
            val result = NBT_PREFIX + Base64.getEncoder().encodeToString(nbtEncoder(item))

            // シリアライゼーションの整合性を検証（ラウンドトリップテスト）
            val verified = verifySerializedItem(result, item)
            if (!verified) {
                logger.severe("[SERIALIZE] Round-trip verification FAILED for item: ${item.type.name}, " +
                    "hasCustomMeta=${item.hasItemMeta()}, " +
                    "hasPDC=${item.itemMeta?.persistentDataContainer?.keys?.isNotEmpty() == true}, " +
                    "PDC keys=${item.itemMeta?.persistentDataContainer?.keys?.map { it.key }}")
            }

            result
        } catch (e: Exception) {
            logger.severe("[SERIALIZE] Failed to serialize item: ${item.type.name}, " +
                "amount=${item.amount}, " +
                "hasCustomMeta=${item.hasItemMeta()}, " +
                "error=${e.javaClass.simpleName}: ${e.message}")
            e.printStackTrace()
            ""
        }
    }

    fun deserializeItemStack(data: String): ItemStack? {
        val format = detectFormat(data)
        if (format == ItemDataFormat.BLANK) {
            logger.severe("[DESERIALIZE] Attempted to deserialize blank/empty item data! Item was likely lost during serialization.")
            return null
        }
        return try {
            when (format) {
                ItemDataFormat.NBT -> nbtDecoder(Base64.getDecoder().decode(data.substring(NBT_PREFIX.length)))
                else -> legacyDecoder(Base64.getDecoder().decode(data))
            }
        } catch (e: Exception) {
            logger.severe("[DESERIALIZE] Failed to deserialize item data (format=$format, length=${data.length}), " +
                "error=${e.javaClass.simpleName}: ${e.message}")
            e.printStackTrace()
            null
        }
    }

    /** 旧形式（Java シリアライズ）の読み込み。既存の出品・メールを読むためだけに残している */
    @Suppress("DEPRECATION")
    private fun decodeLegacyJava(bytes: ByteArray): ItemStack =
        org.bukkit.util.io.BukkitObjectInputStream(ByteArrayInputStream(bytes)).use { it.readObject() as ItemStack }

    /**
     * シリアライズ後のデータをデシリアライズして元のアイテムと一致するか検証する。
     * PDCデータやエンチャント等が失われていないかのラウンドトリップテスト。
     */
    private fun verifySerializedItem(serialized: String, original: ItemStack): Boolean {
        return try {
            val restored = deserializeItemStack(serialized) ?: return false

            // 基本的なプロパティの一致を確認
            if (restored.type != original.type) {
                logger.severe("[VERIFY] Material mismatch: ${original.type} -> ${restored.type}")
                return false
            }
            if (restored.amount != original.amount) {
                logger.severe("[VERIFY] Amount mismatch: ${original.amount} -> ${restored.amount}")
                return false
            }

            // メタデータの比較
            val originalMeta = original.itemMeta
            val restoredMeta = restored.itemMeta
            if (originalMeta != null && restoredMeta != null) {
                // PDCキーの比較
                val originalKeys = originalMeta.persistentDataContainer.keys
                val restoredKeys = restoredMeta.persistentDataContainer.keys
                if (originalKeys != restoredKeys) {
                    logger.severe("[VERIFY] PDC keys mismatch! Original=${originalKeys.map { it.key }}, " +
                        "Restored=${restoredKeys.map { it.key }}")
                    return false
                }

                // エンチャントの比較
                if (originalMeta.enchants != restoredMeta.enchants) {
                    logger.severe("[VERIFY] Enchantment mismatch!")
                    return false
                }

                // 表示名の比較
                if (originalMeta.hasDisplayName() != restoredMeta.hasDisplayName() ||
                    (originalMeta.hasDisplayName() && originalMeta.legacyDisplayName != restoredMeta.legacyDisplayName)) {
                    logger.severe("[VERIFY] DisplayName mismatch!")
                    return false
                }
            }

            true
        } catch (e: Exception) {
            logger.severe("[VERIFY] Verification threw exception: ${e.message}")
            false
        }
    }
    
    /** 耐久値の減少量（旧 ItemStack#getDurability 相当。耐久のないアイテムは 0） */
    fun damageOf(item: ItemStack): Int = (item.itemMeta as? Damageable)?.damage ?: 0

    /** カスタムモデルデータの先頭の数値（旧 ItemMeta#getCustomModelData 相当。なければ null） */
    fun customModelDataOf(item: ItemStack): Int? {
        val meta = item.itemMeta ?: return null
        if (!meta.hasCustomModelDataComponent()) return null
        return meta.customModelDataComponent.floats.firstOrNull()?.toInt()
    }

    fun calculateFee(price: Long, isStack: Boolean): Long {
        val baseFee = if (isStack) (price * 0.005).toLong() + 4 else (price * 0.01).toLong() + 1
        return minOf(baseFee, 10000L)
    }
    
    fun removeItemName(item: ItemStack): ItemStack {
        val clone = item.clone()
        val meta = clone.itemMeta
        if (meta != null && meta.hasDisplayName()) {
            meta.legacyDisplayName = null
            clone.itemMeta = meta
        }
        return clone
    }
    
    fun isValidForAuction(item: ItemStack, langManager: com.hacklab.best_auction.utils.LangManager? = null, player: org.bukkit.entity.Player? = null): Pair<Boolean, String> {
        if (item.type.isAir) {
            val message = if (langManager != null && player != null) {
                langManager.getMessage(player, "auction.cannot_auction_air")
            } else {
                "Cannot auction air!"
            }
            return false to message
        }
        
        // Note: Stack quantity validation is now handled in AuctionManager based on config
        
        val meta = item.itemMeta
        if (meta != null) {
            if (meta.hasEnchants() && damageOf(item) > 0) {
                val message = if (langManager != null && player != null) {
                    langManager.getMessage(player, "auction.enchanted_items_full_durability")
                } else {
                    "Enchanted items must be at full durability!"
                }
                return false to message
            }
        }
        
        return true to ""
    }
    
    fun formatPrice(price: Long): String {
        return when {
            price >= 1000000 -> String.format("%.2fM", price / 1000000.0)
            price >= 1000 -> String.format("%.1fK", price / 1000.0)
            else -> price.toString()
        }
    }
    
    fun formatPriceWithCurrency(price: Long, economy: com.hacklab.best_auction.economy.EconomyProvider?, plugin: com.hacklab.best_auction.Main? = null): String {
        return try {
            val formattedAmount = when {
                price >= 1000000 -> String.format("%.2fM", price / 1000000.0)
                price >= 1000 -> String.format("%.1fK", price / 1000.0)
                else -> price.toString()
            }

            // Get fallback currency from config
            val fallbackCurrency = plugin?.config?.getString("currency.fallback_currency") ?: "gil"
            val useVaultFormat = plugin?.config?.getBoolean("currency.use_vault_format") ?: true
            val currencySymbol = plugin?.config?.getString("currency.currency_symbol") ?: ""

            // If economy provider is null, use manual format
            if (economy == null) {
                return if (currencySymbol.isNotBlank()) {
                    "$currencySymbol$formattedAmount"
                } else {
                    "$formattedAmount $fallbackCurrency"
                }
            }

            // If use_vault_format is false, use manual format with economy's currency name
            if (!useVaultFormat) {
                return if (currencySymbol.isNotBlank()) {
                    "$currencySymbol$formattedAmount"
                } else {
                    val currencyName = economy.currencyNamePlural().takeIf { it.isNotBlank() } ?: fallbackCurrency
                    "$formattedAmount $currencyName"
                }
            }

            // Try to get currency format from economy provider
            val economyFormatted = economy.format(price.toDouble())

            // If formatting fails or returns unexpected result, use fallback
            if (economyFormatted.isNullOrBlank() || !economyFormatted.contains(price.toString())) {
                val currencyName = economy.currencyNamePlural().takeIf { it.isNotBlank() } ?: fallbackCurrency
                return "$formattedAmount $currencyName"
            }

            // Replace full amount with abbreviated amount but keep currency format
            economyFormatted.replace(price.toString(), formattedAmount)
        } catch (e: Exception) {
            // Ultimate fallback to default format if any error occurs
            val fallbackCurrency = plugin?.config?.getString("currency.fallback_currency") ?: "gil"
            "${formatPrice(price)} $fallbackCurrency"
        }
    }
    
    fun parseAmount(input: String): Long? {
        val cleanInput = input.replace(",", "").replace(" ", "").lowercase()
        
        return when {
            cleanInput.endsWith("k") -> {
                val number = cleanInput.dropLast(1).toDoubleOrNull()
                if (number != null && number >= 0) (number * 1000).toLong() else null
            }
            cleanInput.endsWith("m") -> {
                val number = cleanInput.dropLast(1).toDoubleOrNull()
                if (number != null && number >= 0) (number * 1000000).toLong() else null
            }
            cleanInput.endsWith("b") -> {
                val number = cleanInput.dropLast(1).toDoubleOrNull()
                if (number != null && number >= 0) (number * 1000000000).toLong() else null
            }
            else -> {
                val number = cleanInput.toLongOrNull()
                if (number != null && number >= 0) number else null
            }
        }
    }
    
    fun formatTimeRemaining(expiresAt: java.time.LocalDateTime, langManager: com.hacklab.best_auction.utils.LangManager, player: org.bukkit.entity.Player): String {
        val now = java.time.LocalDateTime.now()
        val duration = java.time.Duration.between(now, expiresAt)
        
        return when {
            duration.isNegative || duration.isZero -> langManager.getMessage(player, "time.expired")
            duration.toDays() > 0 -> {
                val days = duration.toDays()
                val hours = duration.toHours() % 24
                if (hours > 0) {
                    langManager.getMessage(player, "time.days_hours", "$days", "$hours")
                } else {
                    langManager.getMessage(player, "time.days", "$days")
                }
            }
            duration.toHours() > 0 -> {
                val hours = duration.toHours()
                val minutes = (duration.toMinutes() % 60)
                if (minutes > 0) {
                    langManager.getMessage(player, "time.hours_minutes", "$hours", "$minutes")
                } else {
                    langManager.getMessage(player, "time.hours", "$hours")
                }
            }
            duration.toMinutes() > 0 -> {
                langManager.getMessage(player, "time.minutes", "${duration.toMinutes()}")
            }
            else -> {
                langManager.getMessage(player, "time.seconds", "${duration.seconds}")
            }
        }
    }
    
    fun formatDate(dateTime: java.time.LocalDateTime, plugin: com.hacklab.best_auction.Main?): String {
        return try {
            val dateFormat = plugin?.config?.getString("ui.date_format") ?: "yyyy-MM-dd"
            val formatter = java.time.format.DateTimeFormatter.ofPattern(dateFormat)
            dateTime.format(formatter)
        } catch (e: Exception) {
            // Fallback to default format if pattern is invalid
            dateTime.toLocalDate().toString()
        }
    }
}