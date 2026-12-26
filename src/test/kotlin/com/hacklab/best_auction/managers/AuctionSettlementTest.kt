package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.UUID
import kotlin.test.*

class AuctionSettlementTest {
    private val file = Files.createTempFile("auctions", ".db")
    private val database = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val now = LocalDateTime.of(2026, 1, 2, 3, 4)
    private val seller = UUID.randomUUID()
    private val winner = UUID.randomUUID()
    private val loser = UUID.randomUUID()

    @BeforeTest
    fun setUp() {
        TransactionManager.defaultDatabase = database
        transaction { SchemaUtils.create(AuctionItems, Bids, MailBox, AuctionCredits) }
    }

    @AfterTest
    fun tearDown() {
        TransactionManager.closeAndUnregister(database)
        Files.delete(file)
    }

    private fun listing(expires: LocalDateTime = now) = transaction {
        AuctionItems.insertAndGetId {
            it[sellerUuid] = seller.toString()
            it[sellerName] = "Seller"
            it[itemData] = "original bytes"
            it[startPrice] = 10
            it[currentPrice] = 10
            it[listingFee] = 0
            it[category] = "FOOD"
            it[expiresAt] = expires
        }.value
    }

    private fun bid(id: Int, player: UUID, amount: Long) = transaction {
        Bids.insert {
            it[auctionItem] = id
            it[bidderUuid] = player.toString()
            it[bidderName] = "Bidder"
            it[bidAmount] = amount
        }
    }

    @Test
    fun highestBidWinsOnceAndOnlyLosingBidsAreRefunded() {
        val id = listing()
        bid(id, winner, 60)
        bid(id, loser, 25)
        assertEquals(winner, settleExpired(id, now) { true }?.buyer?.uuid)
        assertNull(settleExpired(id, now) { true })
        transaction {
            assertEquals(0L, Bids.selectAll().count())
            val mail = MailBox.selectAll().single()
            assertEquals(winner.toString(), mail[MailBox.playerUuid])
            assertEquals("original bytes", mail[MailBox.itemData])
            val row = AuctionItems.selectAll().single()
            assertTrue(row[AuctionItems.isSold])
            assertEquals(60L, row[AuctionItems.currentPrice])
        }
        val paid = mutableListOf<Pair<UUID, Long>>()
        repeat(2) { payCredits(deposit = { uuid, amount -> paid.add(uuid to amount) }, warn = { fail(it) }) }
        assertEquals(listOf(seller to 60L, loser to 25L), paid)
    }

    @Test
    fun unsoldItemReturnsOnlyAtTheDeadline() {
        val id = listing()
        listing(now.plusMinutes(1))
        assertNull(settleExpired(id, now.minusSeconds(1)) { true })
        assertEquals(listOf(id), expiredAuctionIds(now))
        assertNull(assertNotNull(settleExpired(id, now) { true }).buyer)
        assertTrue(expiredAuctionIds(now).isEmpty())
        transaction {
            assertEquals(seller.toString(), MailBox.selectAll().single()[MailBox.playerUuid])
            assertEquals(0L, AuctionCredits.selectAll().count())
        }
    }

    @Test
    fun unreadableItemDoesNotConsumeBids() {
        val id = listing()
        bid(id, winner, 60)
        assertFailsWith<IllegalStateException> { settleExpired(id, now) { false } }
        assertEquals(listOf(id), expiredAuctionIds(now))
        transaction {
            assertEquals(1L, Bids.selectAll().count())
            assertEquals(0L, MailBox.selectAll().count())
        }
    }

    @Test
    fun rejectedRefundRetriesWithoutRepeatingSuccessfulPayment() {
        val id = listing()
        bid(id, winner, 60)
        bid(id, loser, 25)
        transaction { settleAuction(AuctionItems.selectAll().single(), Purchase(winner, "Buyer", 80)) }
        val paid = mutableListOf<Pair<UUID, Long>>()
        payCredits(id, deposit = { uuid, amount -> uuid != loser && paid.add(uuid to amount) }, warn = {})
        assertEquals(listOf(seller to 80L), paid)
        payCredits(deposit = { uuid, amount -> paid.add(uuid to amount) }, warn = { fail(it) })
        assertEquals(listOf(seller to 80L, loser to 25L), paid)
    }

    @Test
    fun ambiguousDepositIsHeldForReview() {
        val id = listing()
        bid(id, winner, 60)
        settleExpired(id, now) { true }
        var warned = false
        payCredits(deposit = { _, _ -> error("Provider disconnected") }, warn = { warned = true })
        assertTrue(warned)
        payCredits(deposit = { _, _ -> fail("Attempted double payment") }, warn = { fail(it) })
        transaction { assertTrue(AuctionCredits.selectAll().single()[AuctionCredits.processing]) }
    }

    @Test
    fun rejectedInternalPaymentRollsBackTheCreditRemoval() {
        val id = listing()
        bid(id, winner, 60)
        settleExpired(id, now) { true }
        payCredits(internalEconomy = true, deposit = { _, _ -> false }, warn = {})
        transaction { assertEquals(1L, AuctionCredits.selectAll().count()) }
        payCredits(internalEconomy = true, deposit = { uuid, amount ->
            uuid == seller && amount == 60L
        }, warn = { fail(it) })
        transaction { assertEquals(0L, AuctionCredits.selectAll().count()) }
    }

    @Test
    fun failedBuyoutRollsBackMailCreditsAndBidRemoval() {
        val id = listing(now.plusHours(1))
        bid(id, loser, 25)
        transaction {
            settleAuction(AuctionItems.selectAll().single(), Purchase(winner, "Buyer", 80))
            rollback()
        }
        transaction {
            assertTrue(AuctionItems.selectAll().single()[AuctionItems.isActive])
            assertEquals(1L, Bids.selectAll().count())
            assertEquals(0L, MailBox.selectAll().count())
            assertEquals(0L, AuctionCredits.selectAll().count())
        }
    }
}
