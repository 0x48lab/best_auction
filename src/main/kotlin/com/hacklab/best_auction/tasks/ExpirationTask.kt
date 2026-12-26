package com.hacklab.best_auction.tasks

import com.hacklab.best_auction.Main
import org.bukkit.scheduler.BukkitRunnable

class ExpirationTask(private val plugin: Main) : BukkitRunnable() {
    override fun run() {
        plugin.auctionManager.expireAuctions()
    }
}
