package com.hacklab.best_auction.tasks

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.database.Bids
import com.hacklab.best_auction.utils.ItemUtils
import org.bukkit.scheduler.BukkitRunnable
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDateTime
import java.util.*

class ExpirationTask(private val plugin: Main) : BukkitRunnable() {

    override fun run() {
        val economy = plugin.getEconomyProvider() ?: return

        transaction {
            val now = LocalDateTime.now()
            val expiredItems = AuctionItems.select {
                (AuctionItems.isActive eq true) and
                (AuctionItems.isSold eq false) and
                (AuctionItems.expiresAt less now)
            }

            expiredItems.forEach { row ->
                val itemId = row[AuctionItems.id].value
                val sellerUuid = UUID.fromString(row[AuctionItems.sellerUuid])
                val sellerName = row[AuctionItems.sellerName]
                val itemData = row[AuctionItems.itemData]

                val item = ItemUtils.deserializeItemStack(itemData)
                if (item == null) {
                    plugin.logger.severe("[EXPIRATION] Failed to deserialize item for auction $itemId " +
                        "(seller: $sellerName / $sellerUuid). Item data may be corrupted. " +
                        "Refunding all bidders and marking as inactive.")

                    // 全入札者に返金
                    val bidsToRefund = Bids.select { Bids.auctionItem eq itemId }.toList()
                    bidsToRefund.forEach { bid ->
                        val bidderUuid = UUID.fromString(bid[Bids.bidderUuid])
                        val bidAmount = bid[Bids.bidAmount]
                        val bidder = plugin.server.getOfflinePlayer(bidderUuid)
                        if (economy.hasAccount(bidder)) {
                            economy.depositPlayer(bidder, bidAmount.toDouble())
                        }
                        val onlineBidder = plugin.server.getPlayer(bidderUuid)
                        onlineBidder?.sendMessage("§c${plugin.langManager.getMessage(onlineBidder, "auction.sale_item_lost")}")
                    }
                    Bids.deleteWhere { Bids.auctionItem eq itemId }

                    // 出品者にも通知
                    val onlineSeller = plugin.server.getPlayer(sellerUuid)
                    onlineSeller?.sendMessage("§c${plugin.langManager.getMessage(onlineSeller, "auction.sale_item_lost_seller")}")

                    AuctionItems.update({ AuctionItems.id eq itemId }) {
                        it[AuctionItems.isActive] = false
                    }
                    return@forEach
                }

                // Get all bids for this auction, ordered by amount descending
                val bids = Bids.select { Bids.auctionItem eq itemId }
                    .orderBy(Bids.bidAmount to SortOrder.DESC)
                    .toList()

                if (bids.isNotEmpty()) {
                    // Auction has bids — award to highest bidder
                    val winningBid = bids.first()
                    val winnerUuid = UUID.fromString(winningBid[Bids.bidderUuid])
                    val winnerName = winningBid[Bids.bidderName]
                    val winningAmount = winningBid[Bids.bidAmount]

                    // Send item to winner via mail
                    plugin.mailManager.sendMail(
                        winnerUuid,
                        winnerName,
                        item,
                        plugin.langManager.getMessage("auction.auction_won_mail")
                    )

                    // Pay seller (tax applied inside depositPlayer flow via completeSale pattern)
                    val taxRate = plugin.config.getDouble("auction.tax_rate", 0.03)
                    val tax = (winningAmount * taxRate).toLong()
                    val sellerPayout = winningAmount - tax
                    val seller = plugin.server.getOfflinePlayer(sellerUuid)
                    economy.depositPlayer(seller, sellerPayout.toDouble())

                    // Notify winner if online
                    val winner = plugin.server.getPlayer(winnerUuid)
                    if (winner?.isOnline == true) {
                        winner.sendMessage("§a${plugin.langManager.getMessage(winner, "auction.auction_won", "${ItemUtils.formatPriceWithCurrency(winningAmount, economy, plugin)}")}")
                    }

                    // Notify seller if online
                    if (seller.isOnline) {
                        seller.player?.sendMessage("§a${plugin.langManager.getMessage(seller.player!!, "auction.item_sold", "${ItemUtils.formatPriceWithCurrency(sellerPayout, economy, plugin)}")}")
                    }

                    // Refund all losing bidders
                    bids.drop(1).forEach { bid ->
                        val bidderUuid = UUID.fromString(bid[Bids.bidderUuid])
                        val bidAmount = bid[Bids.bidAmount]
                        val bidder = plugin.server.getOfflinePlayer(bidderUuid)
                        if (economy.hasAccount(bidder)) {
                            economy.depositPlayer(bidder, bidAmount.toDouble())
                        }

                        // Notify losing bidder if online
                        val onlineBidder = plugin.server.getPlayer(bidderUuid)
                        if (onlineBidder?.isOnline == true) {
                            onlineBidder.sendMessage("§e${plugin.langManager.getMessage(onlineBidder, "auction.bid_refunded", "${ItemUtils.formatPriceWithCurrency(bidAmount, economy, plugin)}")}")
                        }
                    }

                    // Delete all bids for this auction
                    Bids.deleteWhere { Bids.auctionItem eq itemId }

                    // Mark as sold
                    AuctionItems.update({ AuctionItems.id eq itemId }) {
                        it[AuctionItems.isActive] = false
                        it[AuctionItems.isSold] = true
                    }

                    plugin.logger.info("Auction $itemId won by $winnerName for $winningAmount (seller: $sellerName, payout: $sellerPayout, tax: $tax)")
                } else {
                    // No bids — return item to seller
                    plugin.mailManager.sendMail(
                        sellerUuid,
                        sellerName,
                        item,
                        plugin.langManager.getMessage("mail.mail_expired")
                    )

                    val seller = plugin.server.getOfflinePlayer(sellerUuid)
                    if (seller.isOnline) {
                        seller.player?.sendMessage("§c${plugin.langManager.getMessage(seller.player!!, "auction.auction_expired_notification")}")
                    }

                    AuctionItems.update({ AuctionItems.id eq itemId }) {
                        it[AuctionItems.isActive] = false
                    }

                    plugin.logger.info("Expired auction item $itemId for seller $sellerName (no bids)")
                }
            }
        }
    }
}
