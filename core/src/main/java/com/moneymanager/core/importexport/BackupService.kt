package com.moneymanager.core.importexport

import androidx.room.withTransaction
import com.moneymanager.core.domain.AccountRecord
import com.moneymanager.core.domain.AppSettingRecord
import com.moneymanager.core.domain.BudgetRecord
import com.moneymanager.core.domain.CategoryRecord
import com.moneymanager.core.domain.CreditCardDetailsRecord
import com.moneymanager.core.domain.CurrencyRecord
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.DebtRecord
import com.moneymanager.core.domain.ExchangeRateRecord
import com.moneymanager.core.domain.ImportBatchRecord
import com.moneymanager.core.domain.MerchantRuleRecord
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.RecurringRuleRecord
import com.moneymanager.core.domain.TagRecord
import com.moneymanager.core.domain.TransactionRecord
import com.moneymanager.core.domain.TransactionSplitRecord
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.TransactionTagEntity
import com.moneymanager.core.persistence.toDomain
import com.moneymanager.core.persistence.toEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class BackupTransactionTag(
    val transactionId: String,
    val tagId: String,
)

@Serializable
data class MoneyManagerBackupV1(
    val schemaVersion: Int = 1,
    val exportedAt: String,
    val currencies: List<CurrencyRecord>,
    val exchangeRates: List<ExchangeRateRecord>,
    val accounts: List<AccountRecord>,
    val creditCardDetails: List<CreditCardDetailsRecord>,
    val categories: List<CategoryRecord>,
    val tags: List<TagRecord>,
    val debts: List<DebtRecord>,
    val recurringRules: List<RecurringRuleRecord>,
    val importBatches: List<ImportBatchRecord>,
    val merchantRules: List<MerchantRuleRecord>,
    val transactions: List<TransactionRecord>,
    val transactionSplits: List<TransactionSplitRecord>,
    val transactionTags: List<BackupTransactionTag>,
    val budgets: List<BudgetRecord>,
    val appSettings: List<AppSettingRecord>,
)

@Serializable
data class EncryptedBackupEnvelope(
    val format: String = "MM_ENC_V1",
    val cipher: String = "AES-256-GCM",
    val kdf: String = "PBKDF2WithHmacSHA256",
    val iterations: Int = PBKDF2_ITERATIONS,
    val saltBase64: String,
    val ivBase64: String,
    val ciphertextBase64: String,
) {
    companion object {
        const val PBKDF2_ITERATIONS = 120_000
    }
}

/**
 * Backup and export engine:
 * 1) `.sqlite` consistent snapshot via SQLite `VACUUM INTO`
 * 2) `.json` versioned v1 backup/restore with optional AES-256-GCM + PBKDF2 password encryption
 * 3) `.csv` universal export with UTF-8 BOM for Excel/Numbers
 */
class BackupService(private val db: MoneyManagerDatabase) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    /**
     * Produces a consistent standalone SQLite snapshot using `VACUUM INTO`.
     */
    fun exportSqliteSnapshot(destinationFile: File): File {
        destinationFile.parentFile?.mkdirs()
        if (destinationFile.exists()) {
            destinationFile.delete()
        }
        val escapedPath = destinationFile.absolutePath.replace("'", "''")
        val sqliteDb = db.openHelper.writableDatabase
        sqliteDb.execSQL("VACUUM INTO '$escapedPath'")
        return destinationFile
    }

    suspend fun exportJsonBytes(password: String? = null): ByteArray {
        val allTxs = mutableListOf<TransactionRecord>()
        var offset = 0
        val pageSize = 500
        while (true) {
            val batch = db.transactionDao().getBatchForBackup(pageSize, offset)
            if (batch.isEmpty()) break
            allTxs.addAll(batch.map { it.toDomain() })
            if (batch.size < pageSize) break
            offset += pageSize
        }

        val backup = MoneyManagerBackupV1(
            schemaVersion = 1,
            exportedAt = DateFormatting.nowUtcIso(),
            currencies = db.currencyDao().getAll().map { it.toDomain() },
            exchangeRates = db.exchangeRateDao().getAll().map { it.toDomain() },
            accounts = db.accountDao().getAll().map { it.toDomain() },
            creditCardDetails = db.accountDao().getAllCreditCardDetails().map { it.toDomain() },
            categories = db.categoryDao().getAll().map { it.toDomain() },
            tags = db.tagDao().getAll().map { it.toDomain() },
            debts = db.debtDao().getAll().map { it.toDomain() },
            recurringRules = db.recurringRuleDao().getAll().map { it.toDomain() },
            importBatches = db.importBatchDao().getAll().map { it.toDomain() },
            merchantRules = db.merchantRuleDao().getAll().map { it.toDomain() },
            transactions = allTxs,
            transactionSplits = db.transactionDao().getAllSplits().map { it.toDomain() },
            transactionTags = db.transactionDao().getAllTransactionTags()
                .map { BackupTransactionTag(it.transactionId, it.tagId) },
            budgets = db.budgetDao().getAll().map { it.toDomain() },
            appSettings = db.appSettingDao().getAll().map { it.toDomain() },
        )

        val plainJsonBytes = json.encodeToString(backup).toByteArray(Charsets.UTF_8)
        if (password.isNullOrEmpty()) {
            return plainJsonBytes
        }

        val encrypted = encryptAesGcm(plainJsonBytes, password)
        return json.encodeToString(encrypted).toByteArray(Charsets.UTF_8)
    }

    fun isEncryptedBackup(bytes: ByteArray): Boolean {
        val text = bytes.toString(Charsets.UTF_8).trimStart()
        return text.contains("\"MM_ENC_V1\"")
    }

    suspend fun restoreJsonBytes(bytes: ByteArray, password: String? = null): Int {
        val text = bytes.toString(Charsets.UTF_8)
        val plainText = if (text.contains("\"MM_ENC_V1\"")) {
            require(!password.isNullOrEmpty()) { "Password is required to decrypt this backup" }
            val envelope = json.decodeFromString<EncryptedBackupEnvelope>(text)
            decryptAesGcm(envelope, password).toString(Charsets.UTF_8)
        } else {
            text
        }

        val backup = json.decodeFromString<MoneyManagerBackupV1>(plainText)
        db.withTransaction {
            db.transactionDao().deleteAll()
            db.budgetDao().deleteAll()
            db.recurringRuleDao().deleteAll()
            db.debtDao().deleteAll()
            db.importBatchDao().deleteAll()
            db.merchantRuleDao().deleteAll()
            db.tagDao().deleteAll()
            db.accountDao().deleteAllAccounts()

            db.currencyDao().upsertAll(backup.currencies.map { it.toEntity() })
            db.exchangeRateDao().upsertAll(backup.exchangeRates.map { it.toEntity() })
            // Upsert parent categories first to satisfy FK constraint
            val parents = backup.categories.filter { it.parentId == null }
            val children = backup.categories.filter { it.parentId != null }
            db.categoryDao().upsertAll(parents.map { it.toEntity() })
            db.categoryDao().upsertAll(children.map { it.toEntity() })

            backup.accounts.forEach { db.accountDao().upsert(it.toEntity()) }
            backup.creditCardDetails.forEach { db.accountDao().upsertCreditCardDetails(it.toEntity()) }
            db.tagDao().upsertAll(backup.tags.map { it.toEntity() })
            backup.debts.forEach { db.debtDao().upsert(it.toEntity()) }
            backup.recurringRules.forEach { db.recurringRuleDao().upsert(it.toEntity()) }
            backup.importBatches.forEach { db.importBatchDao().upsert(it.toEntity()) }
            db.merchantRuleDao().upsertAll(backup.merchantRules.map { it.toEntity() })
            backup.transactions.forEach { db.transactionDao().upsert(it.toEntity()) }
            db.transactionDao().upsertSplits(backup.transactionSplits.map { it.toEntity() })
            db.transactionDao().upsertTransactionTags(
                backup.transactionTags.map { TransactionTagEntity(it.transactionId, it.tagId) }
            )
            backup.budgets.forEach { db.budgetDao().upsert(it.toEntity()) }
            db.appSettingDao().upsertAll(backup.appSettings.map { it.toEntity() })
        }
        return backup.transactions.size
    }

    /**
     * Non-destructive JSON import: never deletes existing data and never modifies existing active
     * accounts or their balances. Imported expense/income transactions are attached to hidden
     * archived accounts (`include_in_net_worth = 0`) so historical analytics work immediately
     * without changing current accounts or Net Worth.
     */
    suspend fun mergeJsonBytes(bytes: ByteArray, password: String? = null): Int {
        val text = bytes.toString(Charsets.UTF_8)
        val plainText = if (text.contains("\"MM_ENC_V1\"")) {
            require(!password.isNullOrEmpty()) { "Password is required to decrypt this backup" }
            val envelope = json.decodeFromString<EncryptedBackupEnvelope>(text)
            decryptAesGcm(envelope, password).toString(Charsets.UTF_8)
        } else {
            text
        }

        val backup = json.decodeFromString<MoneyManagerBackupV1>(plainText)
        var addedCount = 0
        db.withTransaction {
            db.currencyDao().upsertAll(backup.currencies.map { it.toEntity() })
            db.exchangeRateDao().upsertAll(backup.exchangeRates.map { it.toEntity() })

            val existingCatIds = db.categoryDao().getAll().map { it.id }.toHashSet()
            val newParents = backup.categories.filter { it.parentId == null && it.id !in existingCatIds }
            val newChildren = backup.categories.filter { it.parentId != null && it.id !in existingCatIds }
            if (newParents.isNotEmpty()) db.categoryDao().upsertAll(newParents.map { it.toEntity() })
            if (newChildren.isNotEmpty()) db.categoryDao().upsertAll(newChildren.map { it.toEntity() })

            val existingAccIds = db.accountDao().getAll().map { it.id }.toHashSet()
            val accRemap = HashMap<String, String>()
            for (acc in backup.accounts) {
                val histId = "json_hist_${acc.id}"
                accRemap[acc.id] = histId
                if (histId !in existingAccIds) {
                    db.accountDao().upsert(
                        acc.toEntity().copy(
                            id = histId,
                            includeInNetWorth = 0,
                            isArchived = 1,
                            openingBalanceMinor = 0L,
                        ),
                    )
                }
            }

            val existingHashes = db.transactionDao().getAllImportHashes().toHashSet()
            val newTxs = mutableListOf<com.moneymanager.core.persistence.TransactionEntity>()
            val txIdRemap = HashMap<String, String>()
            for (tx in backup.transactions) {
                if (tx.type != com.moneymanager.core.domain.TransactionType.EXPENSE &&
                    tx.type != com.moneymanager.core.domain.TransactionType.INCOME
                ) {
                    continue
                }
                val hash = "json_merge:${tx.id}"
                if (hash in existingHashes || (tx.importHash != null && tx.importHash in existingHashes)) {
                    continue
                }
                val remappedAccId = accRemap[tx.accountId] ?: continue
                val newTxId = "json_hist_${tx.id}"
                txIdRemap[tx.id] = newTxId
                newTxs.add(
                    tx.toEntity().copy(
                        id = newTxId,
                        accountId = remappedAccId,
                        counterAccountId = null,
                        debtId = null,
                        recurringRuleId = null,
                        importBatchId = null,
                        importHash = hash,
                    ),
                )
            }

            if (newTxs.isNotEmpty()) {
                newTxs.chunked(500).forEach { chunk ->
                    db.transactionDao().upsertAll(chunk)
                }
                val remappedSplits = backup.transactionSplits.mapNotNull { split ->
                    val newTxId = txIdRemap[split.transactionId] ?: return@mapNotNull null
                    split.toEntity().copy(
                        id = "json_hist_${split.id}",
                        transactionId = newTxId,
                    )
                }
                if (remappedSplits.isNotEmpty()) {
                    db.transactionDao().upsertSplits(remappedSplits)
                }
            }
            addedCount = newTxs.size
        }
        return addedCount
    }

    /**
     * Exports transactions to universal CSV with UTF-8 BOM (`\uFEFF`) for Excel/Numbers.
     */
    suspend fun exportCsvWithBom(): ByteArray {
        val accountsById = db.accountDao().getAll().associateBy { it.id }
        val categoriesById = db.categoryDao().getAll().associateBy { it.id }
        val currenciesByCode = db.currencyDao().getAll().associateBy { it.code }

        val sb = StringBuilder()
        sb.append('\uFEFF') // UTF-8 BOM
        sb.appendLine("Date,Type,Status,Account,Category,Merchant,Amount,Currency,BaseAmount,BaseCurrency,Note,Source")

        var offset = 0
        val pageSize = 500
        while (true) {
            val batch = db.transactionDao().getBatchForBackup(pageSize, offset)
            if (batch.isEmpty()) break
            for (tx in batch) {
                val exp = currenciesByCode[tx.currencyCode]?.minorUnitExponent ?: 2
                val baseExp = currenciesByCode[tx.baseCurrencyCode]?.minorUnitExponent ?: 2
                val amountMajor = MoneyFormatting.minorToMajor(tx.amountMinor, exp).toPlainString()
                val baseMajor = MoneyFormatting.minorToMajor(tx.baseAmountMinor, baseExp).toPlainString()
                val cols = listOf(
                    tx.occurredAt,
                    tx.type,
                    tx.status,
                    accountsById[tx.accountId]?.name.orEmpty(),
                    tx.categoryId?.let { categoriesById[it]?.name }.orEmpty(),
                    tx.merchant.orEmpty(),
                    amountMajor,
                    tx.currencyCode,
                    baseMajor,
                    tx.baseCurrencyCode,
                    tx.note.orEmpty(),
                    tx.source,
                )
                sb.appendLine(cols.joinToString(",") { escapeCsvCell(it) })
            }
            if (batch.size < pageSize) break
            offset += pageSize
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun escapeCsvCell(raw: String): String {
        // Neutralize spreadsheet formula injection
        val safe = if (raw.isNotEmpty() && raw[0] in charArrayOf('=', '+', '-', '@', '\t', '\r')) {
            "'$raw"
        } else {
            raw
        }
        return if (safe.contains(',') || safe.contains('"') || safe.contains('\n') || safe.contains('\r')) {
            "\"${safe.replace("\"", "\"\"")}\""
        } else {
            safe
        }
    }

    fun encryptAesGcm(plaintext: ByteArray, password: String): EncryptedBackupEnvelope {
        val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val key = deriveAesKey(password, salt, EncryptedBackupEnvelope.PBKDF2_ITERATIONS)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plaintext)

        val enc = Base64.getEncoder()
        return EncryptedBackupEnvelope(
            saltBase64 = enc.encodeToString(salt),
            ivBase64 = enc.encodeToString(iv),
            ciphertextBase64 = enc.encodeToString(ciphertext),
        )
    }

    fun decryptAesGcm(envelope: EncryptedBackupEnvelope, password: String): ByteArray {
        val dec = Base64.getDecoder()
        val salt = dec.decode(envelope.saltBase64)
        val iv = dec.decode(envelope.ivBase64)
        val ciphertext = dec.decode(envelope.ciphertextBase64)
        val key = deriveAesKey(password, salt, envelope.iterations)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun deriveAesKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        val keyBytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }
}
