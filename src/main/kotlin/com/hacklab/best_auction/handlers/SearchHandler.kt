package com.hacklab.best_auction.handlers

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.ui.AuctionUI
import com.hacklab.best_auction.utils.LegacyText
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import io.papermc.paper.event.player.AsyncChatEvent
import java.util.*
import java.util.concurrent.ConcurrentHashMap

class SearchHandler(private val plugin: Main) : Listener {
    
    private val activeSearches = ConcurrentHashMap<UUID, Boolean>()
    
    fun startSearch(player: Player) {
        activeSearches[player.uniqueId] = true
    }
    
    // 入力待ちのチャットは他のプラグイン（チャット整形・外部連携）に渡る前にキャンセルする
    @EventHandler(priority = EventPriority.LOWEST)
    fun onPlayerChat(event: AsyncChatEvent) {
        val player = event.player
        
        if (activeSearches.containsKey(player.uniqueId)) {
            event.isCancelled = true
            activeSearches.remove(player.uniqueId)
            
            val searchTerm = LegacyText.toPlain(event.message()).trim()
            if (searchTerm.isNotEmpty()) {
                plugin.server.scheduler.runTask(plugin, Runnable {
                    AuctionUI.openSearchUI(player, plugin, searchTerm)
                })
            } else {
                player.sendMessage("§c${plugin.langManager.getMessage(player, "ui.search_cancelled")}")
            }
        }
    }
}