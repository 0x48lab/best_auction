package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.AuctionCredits
import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.database.Bids
import com.hacklab.best_auction.database.MailBox
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDateTime
import java.util.UUID

internal data class Purchase(val uuid: UUID, val name: String, val price: Long)

internal data class Settlement(
    val id: Int,
    val seller: UUID,
    val sellerName: String,
    val buyer: Purchase?,
    val refunded: List<UUID>,
    val buyout: Boolean
)

/** Called in the transaction that reads the auction and, for a buyout, charges the difference. */
internal fun settleAuction(row: ResultRow, buyout: Purchase? = null): Settlement {
    val id = row[AuctionItems.id].value
    val seller = UUID.fromString(row[AuctionItems.sellerUuid])
    val sellerName = row[AuctionItems.sellerName]
    val bids = Bids.select { Bids.auctionItem eq id }
        .orderBy(Bids.bidAmount to SortOrder.DESC, Bids.id to SortOrder.ASC)
        .map { Purchase(UUID.fromString(it[Bids.bidderUuid]), it[Bids.bidderName], it[Bids.bidAmount]) }
    val buyer = buyout ?: bids.firstOrNull()
    val refunds = bids.filter { it.uuid != buyer?.uuid }

    check(AuctionItems.update({
        (AuctionItems.id eq id) and AuctionItems.isActive and not(AuctionItems.isSold)
    }) {
        it[isActive] = false
        it[isSold] = buyer != null
        if (buyer != null) it[currentPrice] = buyer.price
    } == 1)

    // Copy the original bytes to avoid losing metadata during a second serialization.
    MailBox.insert {
        it[playerUuid] = (buyer?.uuid ?: seller).toString()
        it[playerName] = buyer?.name ?: sellerName
        it[itemData] = row[AuctionItems.itemData]
        it[reason] = if (buyer == null) "Auction expired - item returned" else "Auction purchase"
        it[createdAt] = LocalDateTime.now()
    }
    fun credit(player: UUID, value: Long) {
        AuctionCredits.insert {
            it[auctionId] = id
            it[recipient] = player.toString()
            it[amount] = value
        }
    }
    if (buyer != null) credit(seller, buyer.price)
    refunds.forEach { credit(it.uuid, it.price) }
    Bids.deleteWhere { auctionItem eq id }
    return Settlement(id, seller, sellerName, buyer, refunds.map { it.uuid }, buyout != null)
}

internal fun expiredAuctionIds(now: LocalDateTime): List<Int> = transaction {
    AuctionItems.slice(AuctionItems.id).select {
        AuctionItems.isActive and not(AuctionItems.isSold) and (AuctionItems.expiresAt lessEq now)
    }.map { it[AuctionItems.id].value }
}

internal fun settleExpired(id: Int, now: LocalDateTime, canRestore: (String) -> Boolean): Settlement? = transaction {
    val row = AuctionItems.select {
        (AuctionItems.id eq id) and AuctionItems.isActive and not(AuctionItems.isSold) and
            (AuctionItems.expiresAt lessEq now)
    }.singleOrNull() ?: return@transaction null
    check(canRestore(row[AuctionItems.itemData])) { "Cannot restore item for auction $id" }
    settleAuction(row)
}

/**
 * Claim each payment before contacting Vault. A rejected deposit can be retried. If Vault
 * throws or the server stops mid-call, leave the claim for review instead of paying twice.
 */
internal fun payCredits(
    auction: Int? = null,
    internalEconomy: Boolean = false,
    deposit: (UUID, Long) -> Boolean,
    warn: (String) -> Unit
) {
    val pending = transaction {
        val query = AuctionCredits.select { not(AuctionCredits.processing) }
        if (auction != null) query.andWhere { AuctionCredits.auctionId eq auction }
        query.toList()
    }
    for (row in pending) {
        val id = row[AuctionCredits.id]
        val uuid = UUID.fromString(row[AuctionCredits.recipient])
        val amount = row[AuctionCredits.amount]
        try {
            if (internalEconomy) {
                // The internal provider uses this same SQLite transaction.
                transaction {
                    val removed = AuctionCredits.deleteWhere {
                        (AuctionCredits.id eq id) and (processing eq false)
                    }
                    if (removed == 1 && !deposit(uuid, amount)) {
                        rollback()
                        warn("Internal credit $id was rejected and will be retried")
                    }
                }
                continue
            }
            val claimed = transaction {
                AuctionCredits.update({ (AuctionCredits.id eq id) and not(AuctionCredits.processing) }) {
                    it[processing] = true
                }
            }
            if (claimed != 1) continue
            if (deposit(uuid, amount)) {
                transaction { AuctionCredits.deleteWhere { AuctionCredits.id eq id } }
            } else {
                transaction { AuctionCredits.update({ AuctionCredits.id eq id }) { it[processing] = false } }
                warn("Credit $id ($amount to $uuid) was rejected and will be retried")
            }
        } catch (e: Exception) {
            warn("Check credit $id ($amount to $uuid) before retrying: ${e.message}")
        }
    }
}
