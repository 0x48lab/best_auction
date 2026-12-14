package com.hacklab.best_auction.database

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.io.File
import java.util.logging.Logger

class DatabaseManager(private val dataFolder: File, private val logger: Logger? = null) {

    /** メインDB（オークション等のローカルデータ） */
    lateinit var mainDb: Database
        private set

    /** 経済DB（MySQL共有 or メインDBと同一） */
    lateinit var economyDb: Database
        private set

    private var economyDataSource: HikariDataSource? = null

    fun init(economyDbConfig: EconomyDbConfig? = null, auctionEnabled: Boolean = true) {
        if (!dataFolder.exists()) {
            dataFolder.mkdirs()
        }

        // メインDB: SQLite（ローカル）
        val dbFile = File(dataFolder, "auction.db")
        mainDb = Database.connect("jdbc:sqlite:${dbFile.absolutePath}", "org.sqlite.JDBC")

        transaction(mainDb) {
            if (auctionEnabled) {
                SchemaUtils.create(AuctionItems, Bids, MailBox, AuctionSettings, PlayerLanguageSettings, CloudSyncStatus, PlayerBalances)
                SchemaUtils.createMissingTablesAndColumns(AuctionItems)
            } else {
                // エコノミーのみモード: 最低限のテーブルだけ作成
                SchemaUtils.create(PlayerBalances, PlayerLanguageSettings)
            }
        }

        // メインDBをデフォルトに設定（他のマネージャーのtransaction{}で使われる）
        TransactionManager.defaultDatabase = mainDb

        // 経済DB: MySQL設定があればMySQL、なければメインDBと同一
        if (economyDbConfig != null) {
            val hikariConfig = HikariConfig().apply {
                jdbcUrl = "jdbc:mysql://${economyDbConfig.host}:${economyDbConfig.port}/${economyDbConfig.database}?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=utf8"
                driverClassName = "com.mysql.cj.jdbc.Driver"
                username = economyDbConfig.username
                password = economyDbConfig.password
                maximumPoolSize = economyDbConfig.maxPoolSize
                minimumIdle = 2
                idleTimeout = 60000
                connectionTimeout = 10000
                maxLifetime = 1800000
                poolName = "BestAuction-Economy"
            }
            economyDataSource = HikariDataSource(hikariConfig)
            economyDb = Database.connect(economyDataSource!!)

            transaction(economyDb) {
                SchemaUtils.create(PlayerBalances)
                SchemaUtils.createMissingTablesAndColumns(PlayerBalances)
            }

            migrateBalancesFromSqlite()
        } else {
            economyDb = mainDb
        }
    }

    /**
     * SQLite側のPlayerBalancesからMySQL側へデータを移行する。
     * MySQL側が空で、SQLite側にデータがある場合のみ実行。
     */
    private fun migrateBalancesFromSqlite() {
        val mysqlCount = transaction(economyDb) {
            PlayerBalances.selectAll().count()
        }
        if (mysqlCount > 0) {
            logger?.info("Economy DB (MySQL) already has $mysqlCount balance records — skipping migration")
            return
        }

        val sqliteRows = transaction(mainDb) {
            PlayerBalances.selectAll().map { row ->
                BalanceRow(
                    playerUuid = row[PlayerBalances.playerUuid],
                    playerName = row[PlayerBalances.playerName],
                    balance = row[PlayerBalances.balance],
                    updatedAt = row[PlayerBalances.updatedAt]
                )
            }
        }

        if (sqliteRows.isEmpty()) {
            logger?.info("No balance data in SQLite to migrate")
            return
        }

        logger?.info("Migrating ${sqliteRows.size} balance records from SQLite to MySQL...")

        transaction(economyDb) {
            for (row in sqliteRows) {
                PlayerBalances.insert {
                    it[playerUuid] = row.playerUuid
                    it[playerName] = row.playerName
                    it[balance] = row.balance
                    it[updatedAt] = row.updatedAt
                }
            }
        }

        logger?.info("Balance migration complete: ${sqliteRows.size} records transferred to MySQL")
    }

    private data class BalanceRow(
        val playerUuid: String,
        val playerName: String,
        val balance: Long,
        val updatedAt: java.time.LocalDateTime
    )

    fun shutdown() {
        economyDataSource?.close()
    }

    data class EconomyDbConfig(
        val host: String,
        val port: Int,
        val database: String,
        val username: String,
        val password: String,
        val maxPoolSize: Int = 5
    )
}
