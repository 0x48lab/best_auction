package com.hacklab.best_auction

import com.hacklab.best_auction.commands.AuctionCommand
import com.hacklab.best_auction.commands.EconomyCommand
import com.hacklab.best_auction.database.DatabaseManager
import com.hacklab.best_auction.economy.EconomyProvider
import com.hacklab.best_auction.economy.InternalEconomy
import com.hacklab.best_auction.economy.VaultEconomy
import com.hacklab.best_auction.economy.VaultEconomyHook
import org.bukkit.plugin.ServicePriority
import com.hacklab.best_auction.handlers.BidHandler
import com.hacklab.best_auction.handlers.SearchHandler
import com.hacklab.best_auction.managers.AuctionManager
import com.hacklab.best_auction.managers.CloudEventManager
import com.hacklab.best_auction.managers.MailManager
import com.hacklab.best_auction.tasks.ExpirationTask
import com.hacklab.best_auction.ui.AuctionUI
import com.hacklab.best_auction.utils.LangManager
import net.milkbowl.vault.economy.Economy
import org.bukkit.command.PluginCommand
import org.bukkit.plugin.java.JavaPlugin
import java.lang.reflect.Constructor

class Main : JavaPlugin() {

    companion object {
        lateinit var instance: Main
            private set
    }

    private lateinit var economyProvider: EconomyProvider
    lateinit var auctionManager: AuctionManager
    lateinit var mailManager: MailManager
    lateinit var cloudEventManager: CloudEventManager
    lateinit var bidHandler: BidHandler
    lateinit var searchHandler: SearchHandler
    lateinit var auctionCommand: AuctionCommand
    private lateinit var databaseManager: DatabaseManager
    lateinit var langManager: LangManager

    /** モジュール有効フラグ */
    var isAuctionEnabled: Boolean = true
        private set
    var isEconomyEnabled: Boolean = true
        private set

    fun getDatabaseManager(): DatabaseManager = databaseManager

    override fun onEnable() {
        instance = this

        // Save default config
        saveDefaultConfig()

        // Read module flags
        isAuctionEnabled = config.getBoolean("modules.auction.enabled", true)
        isEconomyEnabled = config.getBoolean("modules.economy.enabled", true)

        // Initialize language manager
        langManager = LangManager(this)

        // Initialize database first (needed for internal economy)
        databaseManager = DatabaseManager(dataFolder, logger)
        val economyDbConfig = if (isEconomyEnabled) loadEconomyDbConfig() else null
        databaseManager.init(economyDbConfig, isAuctionEnabled)
        if (economyDbConfig != null) {
            logger.info("Economy database: MySQL (${economyDbConfig.host}:${economyDbConfig.port}/${economyDbConfig.database})")
        } else if (isEconomyEnabled) {
            logger.info("Economy database: SQLite (local)")
        }

        // Log module status
        logger.info("Modules: auction=${if (isAuctionEnabled) "ON" else "OFF"}, economy=${if (isEconomyEnabled) "ON" else "OFF"}")

        // Setup economy (if economy module is enabled)
        if (isEconomyEnabled) {
            if (!setupEconomy()) {
                server.pluginManager.disablePlugin(this)
                return
            }
            // Register shortcut economy commands if using internal economy
            registerShortcutCommands()
        }

        // Setup auction components (if auction module is enabled)
        if (isAuctionEnabled) {
            mailManager = MailManager(this)
            cloudEventManager = CloudEventManager(this)
            auctionManager = AuctionManager(this, economyProvider, cloudEventManager)
            bidHandler = BidHandler(this)
            searchHandler = SearchHandler(this)

            server.pluginManager.registerEvents(AuctionUI(), this)
            server.pluginManager.registerEvents(bidHandler, this)
            server.pluginManager.registerEvents(searchHandler, this)

            ExpirationTask(this).runTaskTimer(this, 20L * 60L * 5L, 20L * 60L * 5L)
        }

        // Always register auction command (handles routing based on module flags)
        auctionCommand = AuctionCommand(this)
        getCommand("auction")?.setExecutor(auctionCommand)

        server.pluginManager.registerEvents(com.hacklab.best_auction.ui.LanguageSettingsUI(), this)

        logger.info(langManager.getMessage("general.enabled"))
    }

    override fun onDisable() {
        if (isAuctionEnabled && ::cloudEventManager.isInitialized) {
            cloudEventManager.shutdown()
        }
        if (::databaseManager.isInitialized) {
            databaseManager.shutdown()
        }
        if (::langManager.isInitialized) {
            logger.info(langManager.getMessage("general.disabled"))
        }
    }

    private fun setupEconomy(): Boolean {
        val providerType = config.getString("economy.provider", "auto") ?: "auto"

        when (providerType.lowercase()) {
            "internal" -> {
                // 強制的に内蔵経済を使用
                val internalEconomy = InternalEconomy(this)
                economyProvider = internalEconomy
                registerInternalEconomyToVault(internalEconomy)
                logger.info(langManager.getMessage("general.economy_internal"))
                return true
            }
            "vault" -> {
                // Vaultのみを使用（見つからない場合は失敗）
                val vaultEconomy = trySetupVaultEconomy()
                if (vaultEconomy == null) {
                    logger.severe(langManager.getMessage("general.vault_not_found"))
                    return false
                }
                economyProvider = vaultEconomy
                return true
            }
            else -> {
                // auto: Vaultが利用可能なら使用、そうでなければ内蔵経済
                val vaultEconomy = trySetupVaultEconomy()
                if (vaultEconomy != null) {
                    economyProvider = vaultEconomy
                } else {
                    val internalEconomy = InternalEconomy(this)
                    economyProvider = internalEconomy
                    registerInternalEconomyToVault(internalEconomy)
                    logger.info(langManager.getMessage("general.economy_internal"))
                }
                return true
            }
        }
    }

    /**
     * 内蔵経済システムをVaultに登録して他のプラグインから使用可能にする
     */
    private fun registerInternalEconomyToVault(internalEconomy: InternalEconomy) {
        // VaultまたはVaultUnlockedが存在する場合のみ登録
        val vaultPlugin = server.pluginManager.getPlugin("Vault")
            ?: server.pluginManager.getPlugin("VaultUnlocked")

        if (vaultPlugin != null) {
            val hook = VaultEconomyHook(this, internalEconomy)
            server.servicesManager.register(Economy::class.java, hook, this, ServicePriority.Normal)
            logger.info(langManager.getMessage("general.economy_registered"))
        }
    }

    /**
     * Vault経済システムのセットアップを試みる
     * @return 成功した場合はVaultEconomy、失敗した場合はnull
     */
    private fun trySetupVaultEconomy(): VaultEconomy? {
        // VaultまたはVaultUnlockedをチェック
        val vaultPlugin = server.pluginManager.getPlugin("Vault")
            ?: server.pluginManager.getPlugin("VaultUnlocked")

        if (vaultPlugin == null) {
            return null
        }

        logger.info("Vault API detected: ${vaultPlugin.name} v${vaultPlugin.description.version}")

        val rsp = server.servicesManager.getRegistration(Economy::class.java)
        if (rsp == null) {
            logger.info(langManager.getMessage("general.no_economy_fallback"))
            return null
        }

        val vaultEconomy = VaultEconomy(rsp.provider)
        logger.info(langManager.getMessage("general.economy_found", vaultEconomy.name))
        return vaultEconomy
    }

    fun getEconomyProvider(): EconomyProvider? = if (::economyProvider.isInitialized) economyProvider else null

    /**
     * economy.database セクションからMySQL設定を読み込む
     * 設定が無い or type が mysql でない場合は null（SQLite使用）
     */
    private fun loadEconomyDbConfig(): DatabaseManager.EconomyDbConfig? {
        val section = config.getConfigurationSection("economy.database") ?: return null
        val type = section.getString("type", "sqlite") ?: "sqlite"
        if (type.lowercase() != "mysql") return null

        val host = section.getString("host", "localhost") ?: "localhost"
        val port = section.getInt("port", 3306)
        val database = section.getString("database", "best_auction_economy") ?: "best_auction_economy"
        val username = section.getString("username", "") ?: ""
        val password = section.getString("password", "") ?: ""
        val maxPoolSize = section.getInt("max_pool_size", 5)

        if (username.isEmpty()) {
            logger.warning("economy.database.username is empty - falling back to SQLite")
            return null
        }

        return DatabaseManager.EconomyDbConfig(host, port, database, username, password, maxPoolSize)
    }

    /**
     * 内蔵経済システムを取得（内蔵経済使用時のみ）
     */
    fun getInternalEconomy(): InternalEconomy? {
        return economyProvider as? InternalEconomy
    }

    /**
     * ショートカット経済コマンドを登録
     * 内蔵経済使用時、かつ設定で有効な場合のみ登録
     */
    private fun registerShortcutCommands() {
        // 内蔵経済を使用していない場合は登録しない
        if (economyProvider !is InternalEconomy) {
            logger.info("External economy detected, skipping shortcut command registration")
            return
        }

        // 設定で無効になっている場合は登録しない
        if (!config.getBoolean("economy.register_shortcut_commands", true)) {
            logger.info("Shortcut command registration disabled in config")
            return
        }

        try {
            val commandMap = server.commandMap

            // /balance, /bal, /money コマンド
            val balanceCommand = EconomyCommand(this, EconomyCommand.CommandType.BALANCE)
            registerCommand("balance", balanceCommand, "Check your balance", listOf("bal", "money"))

            // /pay コマンド
            val payCommand = EconomyCommand(this, EconomyCommand.CommandType.PAY)
            registerCommand("pay", payCommand, "Send money to another player", listOf("send"))

            logger.info("Registered shortcut economy commands: /balance, /bal, /money, /pay, /send")
        } catch (e: Exception) {
            logger.warning("Failed to register shortcut economy commands: ${e.message}")
        }
    }

    /**
     * コマンドを動的に登録
     */
    private fun registerCommand(name: String, executor: EconomyCommand, description: String, aliases: List<String> = emptyList()) {
        try {
            val commandMap = server.commandMap

            // PluginCommandのコンストラクタを取得（privateなのでリフレクション使用）
            val constructor: Constructor<PluginCommand> = PluginCommand::class.java.getDeclaredConstructor(
                String::class.java,
                org.bukkit.plugin.Plugin::class.java
            )
            constructor.isAccessible = true

            val command = constructor.newInstance(name, this)
            command.description = description
            command.setExecutor(executor)
            command.tabCompleter = executor
            command.aliases = aliases

            // 既存のコマンドがある場合は登録をスキップ
            val existingCommand = commandMap.getCommand(name)
            if (existingCommand != null) {
                val pluginName = if (existingCommand is PluginCommand) {
                    existingCommand.plugin?.name ?: "unknown"
                } else {
                    "unknown"
                }
                if (existingCommand !is PluginCommand || existingCommand.plugin != this) {
                    logger.info("Command /$name already registered by $pluginName, skipping")
                    return
                }
            }

            commandMap.register(this.name.lowercase(), command)
        } catch (e: Exception) {
            logger.warning("Failed to register command /$name: ${e.message}")
        }
    }
}
