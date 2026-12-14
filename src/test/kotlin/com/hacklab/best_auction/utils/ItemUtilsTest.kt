package com.hacklab.best_auction.utils

import com.hacklab.best_auction.utils.ItemUtils.ItemDataFormat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

/**
 * アイテム保存形式の移行（BukkitObjectOutputStream → ItemStack#serializeAsBytes）。
 * 実際のエンコードはサーバーが必要なので、形式の判定と振り分けを検証する。
 */
class ItemUtilsTest {

    private val originalNbtDecoder = ItemUtils.nbtDecoder
    private val originalLegacyDecoder = ItemUtils.legacyDecoder

    @AfterEach
    fun restore() {
        ItemUtils.nbtDecoder = originalNbtDecoder
        ItemUtils.legacyDecoder = originalLegacyDecoder
    }

    private class Routed(val route: String, val bytes: ByteArray) : RuntimeException()

    private fun captureRoute(data: String): Routed? {
        var captured: Routed? = null
        ItemUtils.nbtDecoder = { captured = Routed("nbt", it); throw captured!! }
        ItemUtils.legacyDecoder = { captured = Routed("legacy", it); throw captured!! }
        assertNull(ItemUtils.deserializeItemStack(data)) // デコーダーが例外 → null（例外は外に漏れない）
        return captured
    }

    @Test
    fun `保存形式を判定できる`() {
        assertEquals(ItemDataFormat.BLANK, ItemUtils.detectFormat(""))
        assertEquals(ItemDataFormat.BLANK, ItemUtils.detectFormat("   "))
        assertEquals(ItemDataFormat.NBT, ItemUtils.detectFormat("nbt:AAAA"))
        // 旧形式: Java シリアライズの Base64（ObjectOutputStream のマジック 0xACED → "rO0"）
        assertEquals(ItemDataFormat.LEGACY_JAVA, ItemUtils.detectFormat("rO0ABXNyABpvcmcuYnVra2l0"))
    }

    @Test
    fun `Base64 の文字に接頭辞の区切りが含まれない（旧形式と衝突しない）`() {
        val bytes = ByteArray(256) { it.toByte() }
        val encoded = Base64.getEncoder().encodeToString(bytes)
        assertTrue(':' !in encoded)
        assertEquals(ItemDataFormat.LEGACY_JAVA, ItemUtils.detectFormat(encoded))
    }

    @Test
    fun `新形式は serializeAsBytes 側でデコードする`() {
        val payload = byteArrayOf(10, 0, 0, 3, 1, 2)
        val routed = captureRoute(ItemUtils.NBT_PREFIX + Base64.getEncoder().encodeToString(payload))!!
        assertEquals("nbt", routed.route)
        assertArrayEquals(payload, routed.bytes)
    }

    @Test
    fun `旧形式の既存データも読める`() {
        val payload = byteArrayOf(0xAC.toByte(), 0xED.toByte(), 0, 5)
        val routed = captureRoute(Base64.getEncoder().encodeToString(payload))!!
        assertEquals("legacy", routed.route)
        assertArrayEquals(payload, routed.bytes)
    }

    @Test
    fun `空データ・壊れたデータは null（例外を投げない）`() {
        assertNull(captureRoute(""))
        // Base64 として不正 → デコーダーまで届かず null
        assertNull(captureRoute("nbt:%%%"))
        assertNull(captureRoute("not base64!!"))
    }

    @Test
    fun `旧形式のデコーダーは本物の Java シリアライズ以外を拒否する`() {
        ItemUtils.legacyDecoder = originalLegacyDecoder
        assertNull(ItemUtils.deserializeItemStack(Base64.getEncoder().encodeToString("garbage".toByteArray())))
    }

    @Test
    fun `価格の入力を解釈できる`() {
        assertEquals(1000L, ItemUtils.parseAmount("1k"))
        assertEquals(1500L, ItemUtils.parseAmount("1.5K"))
        assertEquals(2_500_000_000L, ItemUtils.parseAmount("2.5b"))
        assertEquals(12345L, ItemUtils.parseAmount("12,345"))
        assertNull(ItemUtils.parseAmount("-5"))
        assertNull(ItemUtils.parseAmount("abc"))
    }
}
