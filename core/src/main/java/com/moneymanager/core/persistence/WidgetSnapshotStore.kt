package com.moneymanager.core.persistence

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class WidgetAccountSummary(
    val id: String,
    val name: String,
    val bankProvider: String,
    val balanceMinor: Long,
    val currencyCode: String,
)

@Serializable
data class WidgetUpcomingBill(
    val title: String,
    val amountMinor: Long,
    val currencyCode: String,
    val dueDate: String,
)

@Serializable
data class WidgetSnapshot(
    val netWorthMinor: Long = 0L,
    val baseCurrencyCode: String = "KZT",
    val monthIncomeMinor: Long = 0L,
    val monthExpenseMinor: Long = 0L,
    val pendingInboxCount: Int = 0,
    val isMasked: Boolean = false,
    val topAccounts: List<WidgetAccountSummary> = emptyList(),
    val upcomingBills: List<WidgetUpcomingBill> = emptyList(),
    val updatedAtIso: String = "",
)

/**
 * Single-Writer snapshot store for the Glance AppWidget.
 * The main app atomically writes `widget-snapshot.json` into `filesDir`;
 * the widget reads ONLY this JSON file and NEVER opens Room/SQLite.
 */
class WidgetSnapshotStore(private val baseDir: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    val snapshotFile: File
        get() = File(baseDir, SNAPSHOT_FILE_NAME)

    fun write(snapshot: WidgetSnapshot) {
        if (!baseDir.exists()) {
            baseDir.mkdirs()
        }
        val target = snapshotFile
        val tmp = File(baseDir, "$SNAPSHOT_FILE_NAME.tmp.${System.nanoTime()}")
        val encoded = json.encodeToString(snapshot)
        tmp.writeText(encoded, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(encoded, Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun read(): WidgetSnapshot? {
        val target = snapshotFile
        if (!target.exists()) return null
        return runCatching {
            json.decodeFromString<WidgetSnapshot>(target.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    companion object {
        const val SNAPSHOT_FILE_NAME = "widget-snapshot.json"
    }
}
