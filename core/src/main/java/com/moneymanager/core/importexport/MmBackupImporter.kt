package com.moneymanager.core.importexport

import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CategoryKind
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.CurrencyRecord
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ExchangeRateRecord
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.MoneyFormatting
import com.moneymanager.core.domain.RateSource
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.persistence.AccountEntity
import com.moneymanager.core.persistence.AppSettingEntity
import com.moneymanager.core.persistence.CategoryEntity
import com.moneymanager.core.persistence.ImportBatchEntity
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.SeedData
import com.moneymanager.core.persistence.SystemCategoryIds
import com.moneymanager.core.persistence.TransactionEntity
import com.moneymanager.core.persistence.toEntity
import com.moneymanager.core.services.FxConverter
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream

enum class MmBackupImportMode {
    HISTORY_ONLY,
    MERGE,
    REPLACE,
}

data class MmBackupPreview(
    val fileName: String,
    val defaultCurrency: String,
    val accountCount: Int,
    val archivedAccountCount: Int,
    val customCategoryCount: Int,
    val expenseCount: Int,
    val incomeCount: Int,
    val adjustmentCount: Int,
    val transferCount: Int,
    val exchangeRateCount: Int,
    val currencies: List<String>,
    val earliestDate: String?,
    val latestDate: String?,
    val sampleAccountNames: List<String>,
) {
    val totalRecordsCount: Int
        get() = expenseCount + incomeCount + adjustmentCount + transferCount
}

data class MmBackupImportResult(
    val batchId: String,
    val mode: MmBackupImportMode,
    val accountsImported: Int,
    val categoriesImported: Int,
    val transactionsImported: Int,
    val transfersImported: Int,
    val skippedDuplicates: Int,
    val exchangeRatesImported: Int,
    val defaultCurrency: String,
)

/**
 * On-device importer for `.mmbackup` archives (Innim Money Manager / Finance Wallet).
 *
 * Container format:
 * - Optional 8-byte binary header (`08 08 08 08 08 08 08 08`) followed by a standard ZIP archive.
 * - Inside the ZIP: `MyFinance.db` (unencrypted SQLite 3) and `backup_meta` (JSON).
 *
 * All monetary amounts are kept in exact `Long` minor units (fiat exp=2, JPY exp=0, crypto `ct:*` exp=8)
 * with exact account-balance reconciliation verified against `account_balance`.
 */
class MmBackupImporter(
    private val db: MoneyManagerDatabase,
    private val cacheDir: File,
    private val fxConverter: FxConverter = FxConverter(db),
) {
    fun isMmBackup(bytes: ByteArray): Boolean {
        val zipOffset = findZipOffset(bytes)
        if (zipOffset < 0) return false
        return runCatching {
            ZipInputStream(ByteArrayInputStream(bytes, zipOffset, bytes.size - zipOffset)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory && entry.name.endsWith(".db", ignoreCase = true)) {
                        val header = ByteArray(SQLITE_MAGIC.size)
                        val read = readFully(zis, header)
                        if (read == SQLITE_MAGIC.size && header.contentEquals(SQLITE_MAGIC)) {
                            return@runCatching true
                        }
                    }
                    zis.closeEntry()
                }
                false
            }
        }.getOrDefault(false)
    }

    fun inspect(bytes: ByteArray, fileName: String): MmBackupPreview {
        val parsed = parseBackupBytes(bytes)
        return MmBackupPreview(
            fileName = fileName,
            defaultCurrency = parsed.defaultCurrency,
            accountCount = parsed.accounts.count { it.isArchived == 0 },
            archivedAccountCount = parsed.accounts.count { it.isArchived == 1 },
            customCategoryCount = parsed.customCategories.size,
            expenseCount = parsed.expenseCount,
            incomeCount = parsed.incomeCount,
            adjustmentCount = parsed.adjustmentCount,
            transferCount = parsed.transferCount,
            exchangeRateCount = parsed.exchangeRates.size,
            currencies = parsed.currencies.map { it.code }.sorted(),
            earliestDate = parsed.earliestDate,
            latestDate = parsed.latestDate,
            sampleAccountNames = parsed.accounts.filter { it.isArchived == 0 }.take(6).map { it.name },
        )
    }

    suspend fun importBytes(
        bytes: ByteArray,
        fileName: String?,
        mode: MmBackupImportMode = MmBackupImportMode.HISTORY_ONLY,
    ): MmBackupImportResult {
        val parsed = parseBackupBytes(bytes)
        val nowIso = DateFormatting.nowUtcIso()
        val batchId = UUID.randomUUID().toString()

        return db.withTransaction {
            if (mode == MmBackupImportMode.REPLACE) {
                db.transactionDao().deleteAll()
                db.budgetDao().deleteAll()
                db.recurringRuleDao().deleteAll()
                db.debtDao().deleteAll()
                db.importBatchDao().deleteAll()
                db.merchantRuleDao().deleteAll()
                db.tagDao().deleteAll()
                db.accountDao().deleteAllAccounts()
                db.categoryDao().deleteNonSystem()
            }

            // Ensure base system currencies & system categories exist before FK-constrained inserts
            db.currencyDao().upsertAll(CurrencyCode.defaultCurrencies.map { it.toEntity() })
            db.currencyDao().upsertAll(parsed.currencies.map { it.toEntity() })
            if (db.categoryDao().getAll().none { it.isSystem == 1 }) {
                db.categoryDao().upsertAll(SeedData.systemCategories(nowIso))
            }
            if (parsed.customCategories.isNotEmpty()) {
                val existingCatIds = db.categoryDao().getAll().map { it.id }.toHashSet()
                val newCategories = if (mode == MmBackupImportMode.REPLACE) {
                    parsed.customCategories
                } else {
                    parsed.customCategories.filter { it.id !in existingCatIds }
                }
                if (newCategories.isNotEmpty()) {
                    db.categoryDao().upsertAll(newCategories)
                }
            }
            if (parsed.exchangeRates.isNotEmpty()) {
                db.exchangeRateDao().upsertAll(parsed.exchangeRates.map { it.toEntity() })
            }

            val existingAccountsById = db.accountDao().getAll().associateBy { it.id }
            val existingBalancesBefore = if (mode == MmBackupImportMode.MERGE) {
                db.accountDao().getAllBalances().associate { it.accountId to it.currentBalanceMinor }
            } else {
                emptyMap()
            }

            val accountIdRemap = HashMap<String, String>()
            var accountsAdded = 0
            when (mode) {
                MmBackupImportMode.REPLACE -> {
                    parsed.accounts.forEach { acc ->
                        db.accountDao().upsert(acc)
                        accountIdRemap[acc.id] = acc.id
                    }
                    accountsAdded = parsed.accounts.size
                }
                MmBackupImportMode.MERGE -> {
                    parsed.accounts.forEach { acc ->
                        accountIdRemap[acc.id] = acc.id
                        if (acc.id !in existingAccountsById) {
                            db.accountDao().upsert(acc)
                            accountsAdded++
                        }
                    }
                }
                MmBackupImportMode.HISTORY_ONLY -> {
                    // Store imported historical transactions on hidden archived accounts so
                    // current accounts, balances, and Net Worth remain 100% untouched.
                    parsed.accounts.forEach { acc ->
                        val histId = "mm_hist_${acc.id}"
                        accountIdRemap[acc.id] = histId
                        if (histId !in existingAccountsById) {
                            db.accountDao().upsert(
                                acc.copy(
                                    id = histId,
                                    includeInNetWorth = 0,
                                    isArchived = 1,
                                    openingBalanceMinor = 0L,
                                ),
                            )
                        }
                    }
                    accountsAdded = 0
                }
            }

            val existingHashes = if (mode != MmBackupImportMode.REPLACE) {
                db.transactionDao().getAllImportHashes().toHashSet()
            } else {
                emptySet()
            }

            val toInsert = mutableListOf<TransactionEntity>()
            var skipped = 0
            var txImported = 0
            var trImported = 0

            for (tx in parsed.transactions) {
                if (mode == MmBackupImportMode.HISTORY_ONLY &&
                    tx.type != TransactionType.EXPENSE.dbValue &&
                    tx.type != TransactionType.INCOME.dbValue
                ) {
                    continue
                }
                val mappedHash = if (mode == MmBackupImportMode.HISTORY_ONLY && tx.importHash != null) {
                    "hist:${tx.importHash}"
                } else {
                    tx.importHash
                }
                if (mappedHash != null && mappedHash in existingHashes) {
                    skipped++
                    continue
                }
                if (tx.importHash != null && tx.importHash in existingHashes) {
                    skipped++
                    continue
                }
                val remappedAccId = accountIdRemap[tx.accountId] ?: tx.accountId
                val remappedCounterId = tx.counterAccountId?.let { accountIdRemap[it] ?: it }
                val remappedId = if (mode == MmBackupImportMode.HISTORY_ONLY) "hist_${tx.id}" else tx.id
                toInsert.add(
                    tx.copy(
                        id = remappedId,
                        accountId = remappedAccId,
                        counterAccountId = remappedCounterId,
                        importHash = mappedHash,
                        importBatchId = batchId,
                    ),
                )
                if (tx.type == TransactionType.TRANSFER.dbValue) {
                    trImported++
                } else {
                    txImported++
                }
            }

            val batch = ImportBatchEntity(
                id = batchId,
                source = ImportSource.MMBACKUP.dbValue,
                fileName = fileName,
                importedCount = toInsert.size,
                skippedCount = skipped,
                reconciledCount = 0,
                createdAt = nowIso,
            )
            db.importBatchDao().insert(batch)

            toInsert.chunked(BATCH_INSERT_SIZE).forEach { chunk ->
                db.transactionDao().upsertAll(chunk)
            }

            // In MERGE mode, preserve the pre-existing balance of any account that already existed
            // before this import so historical merged records do not distort current balances.
            if (mode == MmBackupImportMode.MERGE && existingAccountsById.isNotEmpty() && toInsert.isNotEmpty()) {
                val touchedExistingIds = toInsert.flatMap { listOfNotNull(it.accountId, it.counterAccountId) }
                    .filter { it in existingAccountsById }
                    .toSet()
                if (touchedExistingIds.isNotEmpty()) {
                    val balancesAfter = db.accountDao().getAllBalances().associate { it.accountId to it.currentBalanceMinor }
                    for (accId in touchedExistingIds) {
                        val accBefore = existingAccountsById[accId] ?: continue
                        val balBefore = existingBalancesBefore[accId] ?: accBefore.openingBalanceMinor
                        val balAfter = balancesAfter[accId] ?: accBefore.openingBalanceMinor
                        val delta = Math.subtractExact(balBefore, balAfter)
                        if (delta != 0L) {
                            db.accountDao().updateOpeningBalance(
                                accId,
                                Math.addExact(accBefore.openingBalanceMinor, delta),
                                nowIso,
                            )
                        }
                    }
                }
            }

            // Update settings so app base currency matches imported backup only on full REPLACE
            val settingsUpdates = mutableListOf(
                AppSettingEntity(AppSettingKeys.ONBOARDING_COMPLETED, "true", nowIso),
            )
            if (mode == MmBackupImportMode.REPLACE) {
                settingsUpdates.add(AppSettingEntity(AppSettingKeys.BASE_CURRENCY, parsed.defaultCurrency, nowIso))
            }
            db.appSettingDao().upsertAll(settingsUpdates)

            MmBackupImportResult(
                batchId = batchId,
                mode = mode,
                accountsImported = accountsAdded,
                categoriesImported = parsed.customCategories.size,
                transactionsImported = txImported,
                transfersImported = trImported,
                skippedDuplicates = skipped,
                exchangeRatesImported = parsed.exchangeRates.size,
                defaultCurrency = parsed.defaultCurrency,
            )
        }
    }

    private fun parseBackupBytes(bytes: ByteArray): ParsedMmBackup {
        val tempFile = extractDatabaseToTempFile(bytes)
        try {
            val sqlite = SQLiteDatabase.openDatabase(
                tempFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY,
            )
            return sqlite.use { readMyFinanceDb(it) }
        } finally {
            tempFile.delete()
        }
    }

    private fun extractDatabaseToTempFile(bytes: ByteArray): File {
        val zipOffset = findZipOffset(bytes)
        require(zipOffset >= 0) { "Not a valid .mmbackup archive (missing ZIP signature)" }

        cacheDir.mkdirs()
        val tempFile = File.createTempFile("mmbackup_", ".db", cacheDir)
        var found = false
        try {
            ZipInputStream(ByteArrayInputStream(bytes, zipOffset, bytes.size - zipOffset)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory && entry.name.endsWith(".db", ignoreCase = true)) {
                        var totalWritten = 0L
                        FileOutputStream(tempFile).use { fos ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val n = zis.read(buf)
                                if (n <= 0) break
                                totalWritten += n
                                require(totalWritten <= MAX_EXTRACTED_DB_BYTES) {
                                    "Backup database exceeds maximum supported size"
                                }
                                fos.write(buf, 0, n)
                            }
                        }
                        found = true
                        zis.closeEntry()
                        break
                    }
                    zis.closeEntry()
                }
            }
            require(found) { "Backup archive does not contain a SQLite .db database" }

            // Verify SQLite magic header
            val magic = ByteArray(SQLITE_MAGIC.size)
            tempFile.inputStream().use { readFully(it, magic) }
            require(magic.contentEquals(SQLITE_MAGIC)) { "Extracted database is not a valid SQLite 3 file" }
            return tempFile
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
    }

    private fun readMyFinanceDb(sqlite: SQLiteDatabase): ParsedMmBackup {
        val nowIso = DateFormatting.nowUtcIso()
        val rawDefaultCurrency = readDefaultCurrency(sqlite)
        val defaultCurrency = normalizeCurrencyCode(rawDefaultCurrency)

        val currenciesByCode = LinkedHashMap<String, CurrencyRecord>()
        fun registerCurrency(rawCode: String?): String {
            val code = normalizeCurrencyCode(rawCode ?: rawDefaultCurrency)
            if (code !in currenciesByCode) {
                currenciesByCode[code] = buildCurrencyRecord(rawCode ?: rawDefaultCurrency, code)
            }
            return code
        }
        registerCurrency(rawDefaultCurrency)

        // 1. Exchange rates
        val exchangeRates = readExchangeRates(sqlite, defaultCurrency, ::registerCurrency, nowIso)

        // 2. Accounts (active & archived, excluding soft-deleted isRemoved=1)
        val rawAccounts = readAccounts(sqlite)
        val rawAccountByUid = LinkedHashMap<String, RawAccount>()
        val accountEntities = mutableListOf<AccountEntity>()
        for (raw in rawAccounts) {
            val normCur = registerCurrency(raw.currencyCode)
            rawAccountByUid[raw.uid] = raw
            accountEntities.add(
                AccountEntity(
                    id = accountIdFor(raw.uid),
                    name = raw.title.trim().ifBlank { "Account" },
                    type = inferAccountType(raw.title, raw.icon).dbValue,
                    bankProvider = inferBankProvider(raw.title, raw.icon).dbValue,
                    currencyCode = normCur,
                    openingBalanceMinor = 0L,
                    iconName = mapAccountIcon(raw.icon, inferAccountType(raw.title, raw.icon)),
                    colorHex = argbLongToHex(raw.color, "#0A84FF"),
                    includeInNetWorth = if (raw.ignoreInBalance == 0) 1 else 0,
                    isArchived = if (raw.isArchived == 1 || raw.isActive == 0) 1 else 0,
                    sortOrder = raw.position,
                    createdAt = normalizeIsoTimestamp(raw.created, nowIso),
                    updatedAt = normalizeIsoTimestamp(raw.modified, nowIso),
                )
            )
        }

        // 3. Categories
        val rawCategories = readCategories(sqlite)
        val categoryIdMap = LinkedHashMap<String, String>()
        val customCategoryEntities = mutableListOf<CategoryEntity>()
        var customOrder = 100
        for (cat in rawCategories) {
            val systemMapped = DEFAULT_CATEGORY_SYSTEM_MAP[cat.uid]
            if (systemMapped != null) {
                categoryIdMap[cat.uid] = systemMapped
                continue
            }
            val customId = categoryIdFor(cat.uid)
            categoryIdMap[cat.uid] = customId
            val displayName = cat.title.trim().ifBlank {
                DEFAULT_CATEGORY_FALLBACK_NAMES[cat.uid] ?: cat.uid.removePrefix("Default").ifBlank { "Category" }
            }
            val kind = if (cat.type.equals("Income", ignoreCase = true)) {
                CategoryKind.INCOME.dbValue
            } else {
                CategoryKind.EXPENSE.dbValue
            }
            customCategoryEntities.add(
                CategoryEntity(
                    id = customId,
                    parentId = null,
                    name = displayName,
                    kind = kind,
                    iconName = mapCategoryIcon(cat.icon, kind),
                    colorHex = argbLongToHex(cat.color, "#8E8E93"),
                    isSystem = 0,
                    isArchived = if (cat.isArchived == 1) 1 else 0,
                    sortOrder = if (cat.position > 0) cat.position + 20 else customOrder++,
                    createdAt = normalizeIsoTimestamp(cat.created, nowIso),
                )
            )
        }

        // 4. Sync links (Transaction -> Account/Category, Transfer -> FromAccount/ToAccount)
        val txAccountLinks = HashMap<String, String>()
        val txCategoryLinks = HashMap<String, String>()
        val transferFromLinks = HashMap<String, String>()
        val transferToLinks = HashMap<String, String>()
        sqlite.rawQuery(
            """
            SELECT entityType, entityUid, otherType, otherUid
            FROM sync_link
            WHERE COALESCE(isRemoved, 0) = 0
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val entityType = c.getString(0) ?: continue
                val entityUid = c.getString(1) ?: continue
                val otherType = c.getString(2) ?: continue
                val otherUid = c.getString(3) ?: continue
                when {
                    entityType == "Transaction" && otherType == "Account" -> txAccountLinks[entityUid] = otherUid
                    entityType == "Transaction" && otherType == "Category" -> txCategoryLinks[entityUid] = otherUid
                    entityType == "Transfer" && otherType == "FromAccount" -> transferFromLinks[entityUid] = otherUid
                    entityType == "Transfer" && otherType == "ToAccount" -> transferToLinks[entityUid] = otherUid
                }
            }
        }

        val transactions = mutableListOf<TransactionEntity>()
        var expenseCount = 0
        var incomeCount = 0
        var adjustmentCount = 0
        var transferCount = 0
        var earliestDate: String? = null
        var latestDate: String? = null

        fun trackDate(dateStr: String?) {
            if (dateStr.isNullOrBlank() || dateStr.length < 10) return
            val d = dateStr.substring(0, 10)
            if (earliestDate == null || d < earliestDate!!) earliestDate = d
            if (latestDate == null || d > latestDate!!) latestDate = d
        }

        // 5. Transactions (Income, Expense, and uncategorized Balance Adjustments)
        val baseExp = currenciesByCode[defaultCurrency]?.minorUnitExponent ?: CurrencyCode.exponentFor(defaultCurrency)
        sqlite.rawQuery(
            """
            SELECT uid, created, modified, type,
                   amountInDefaultCurrency, amountInRealCurrency, realCurrencyCode,
                   amountInAccountCurrency, accountCurrencyCode, date, comment
            FROM `transaction`
            WHERE COALESCE(isRemoved, 0) = 0
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val uid = c.getString(0) ?: continue
                val accUid = txAccountLinks[uid] ?: continue
                val rawAcc = rawAccountByUid[accUid] ?: continue // Skip tx on removed accounts

                val created = c.getString(1)
                val modified = c.getString(2)
                val rawType = c.getString(3) ?: continue
                val amtDefault = if (c.isNull(4)) 0L else c.getLong(4)
                val amtReal = if (c.isNull(5)) null else c.getLong(5)
                val rawRealCur = c.getString(6)
                val amtAcc = if (c.isNull(7)) null else c.getLong(7)
                val dateStr = c.getString(9)
                val comment = c.getString(10)?.trim().orEmpty()

                val amountMinor = when {
                    amtAcc != null -> amtAcc
                    rawRealCur != null && rawRealCur == rawAcc.currencyCode && amtReal != null -> amtReal
                    else -> amtDefault
                }
                if (amountMinor <= 0L) continue

                val accountCurrency = registerCurrency(rawAcc.currencyCode)
                val accExp = currenciesByCode[accountCurrency]?.minorUnitExponent
                    ?: CurrencyCode.exponentFor(accountCurrency)
                val baseAmountMinor = if (accountCurrency == defaultCurrency) {
                    amountMinor
                } else {
                    amtDefault.coerceAtLeast(0L)
                }

                val fxRateMicros = computeFxRateMicros(
                    amountMinor = amountMinor,
                    fromCurrency = accountCurrency,
                    fromExp = accExp,
                    baseAmountMinor = baseAmountMinor,
                    baseCurrency = defaultCurrency,
                    baseExp = baseExp,
                )

                val linkedCatUid = txCategoryLinks[uid]
                val mappedCategoryId = linkedCatUid?.let { categoryIdMap[it] }
                val isIncome = rawType.equals("Income", ignoreCase = true)

                val txType = when {
                    mappedCategoryId == null && comment.isBlank() -> {
                        adjustmentCount++
                        if (isIncome) TransactionType.ADJUSTMENT_IN else TransactionType.ADJUSTMENT_OUT
                    }
                    isIncome -> {
                        incomeCount++
                        TransactionType.INCOME
                    }
                    else -> {
                        expenseCount++
                        TransactionType.EXPENSE
                    }
                }

                val foreignNote = if (rawRealCur != null && rawRealCur != rawAcc.currencyCode && amtReal != null && amtReal > 0L) {
                    val realNorm = registerCurrency(rawRealCur)
                    val realRec = currenciesByCode[realNorm] ?: CurrencyCode.recordFor(realNorm)
                    val formatted = MoneyFormatting.format(
                        amountMinor = amtReal,
                        currencyCode = realNorm,
                        exponent = realRec.minorUnitExponent,
                        symbol = realRec.symbol,
                        stripZeroDecimals = true,
                    )
                    "Original: $formatted"
                } else {
                    null
                }

                val merchant = when {
                    comment.isNotBlank() -> comment
                    txType == TransactionType.ADJUSTMENT_IN || txType == TransactionType.ADJUSTMENT_OUT ->
                        "Balance Adjustment"
                    else -> null
                }

                val occurredAt = resolveOccurredAtIso(dateStr, created, nowIso)
                trackDate(dateStr)

                transactions.add(
                    TransactionEntity(
                        id = "mm_tx_$uid",
                        type = txType.dbValue,
                        status = TransactionStatus.POSTED.dbValue,
                        accountId = accountIdFor(accUid),
                        amountMinor = amountMinor,
                        currencyCode = accountCurrency,
                        baseCurrencyCode = defaultCurrency,
                        baseAmountMinor = baseAmountMinor,
                        fxRateMicros = fxRateMicros,
                        categoryId = mappedCategoryId,
                        merchant = merchant,
                        rawMerchant = comment.ifBlank { null },
                        note = foreignNote,
                        occurredAt = occurredAt,
                        source = ImportSource.MMBACKUP.dbValue,
                        isReconciled = 1,
                        importHash = "mmbackup:tx:$uid",
                        createdAt = normalizeIsoTimestamp(created, nowIso),
                        updatedAt = normalizeIsoTimestamp(modified, nowIso),
                    )
                )
            }
        }

        // 6. Transfers (including cross-currency & crypto transfers)
        sqlite.rawQuery(
            """
            SELECT uid, created, modified, fromAmount, fromCurrencyCode,
                   toAmount, toCurrencyCode, date, comment
            FROM `transfer`
            WHERE COALESCE(isRemoved, 0) = 0
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val uid = c.getString(0) ?: continue
                val fromUid = transferFromLinks[uid] ?: continue
                val toUid = transferToLinks[uid] ?: continue
                if (fromUid == toUid) continue
                val fromAcc = rawAccountByUid[fromUid] ?: continue
                val toAcc = rawAccountByUid[toUid] ?: continue

                val created = c.getString(1)
                val modified = c.getString(2)
                val fromAmount = if (c.isNull(3)) 0L else c.getLong(3)
                val rawFromCur = c.getString(4) ?: fromAcc.currencyCode
                val toAmount = if (c.isNull(5)) fromAmount else c.getLong(5)
                val rawToCur = c.getString(6) ?: toAcc.currencyCode
                val dateStr = c.getString(7)
                val comment = c.getString(8)?.trim().orEmpty()

                if (fromAmount <= 0L || toAmount <= 0L) continue

                val fromCurrency = registerCurrency(fromAcc.currencyCode.ifBlank { rawFromCur })
                val toCurrency = registerCurrency(toAcc.currencyCode.ifBlank { rawToCur })
                val fromExp = currenciesByCode[fromCurrency]?.minorUnitExponent
                    ?: CurrencyCode.exponentFor(fromCurrency)

                val (baseAmountMinor, fxRateMicros) = when {
                    fromCurrency == defaultCurrency -> fromAmount to FxConverter.MICROS_SCALE_LONG
                    toCurrency == defaultCurrency -> {
                        val rate = computeFxRateMicros(fromAmount, fromCurrency, fromExp, toAmount, defaultCurrency, baseExp)
                        toAmount to rate
                    }
                    else -> {
                        val conv = fxConverter.convertUsingRates(
                            amountMinor = fromAmount,
                            fromCurrency = fromCurrency,
                            toCurrency = defaultCurrency,
                            rates = exchangeRates,
                            fromExponent = fromExp,
                            toExponent = baseExp,
                        )
                        conv.convertedMinor to conv.rateMicros
                    }
                }

                val occurredAt = resolveOccurredAtIso(dateStr, created, nowIso)
                trackDate(dateStr)
                transferCount++

                transactions.add(
                    TransactionEntity(
                        id = "mm_tr_$uid",
                        type = TransactionType.TRANSFER.dbValue,
                        status = TransactionStatus.POSTED.dbValue,
                        accountId = accountIdFor(fromUid),
                        amountMinor = fromAmount,
                        currencyCode = fromCurrency,
                        counterAccountId = accountIdFor(toUid),
                        counterAmountMinor = toAmount,
                        counterCurrencyCode = toCurrency,
                        feeMinor = 0L,
                        baseCurrencyCode = defaultCurrency,
                        baseAmountMinor = baseAmountMinor,
                        fxRateMicros = fxRateMicros,
                        categoryId = null,
                        merchant = comment.ifBlank { null },
                        note = comment.ifBlank { null },
                        occurredAt = occurredAt,
                        source = ImportSource.MMBACKUP.dbValue,
                        isReconciled = 1,
                        importHash = "mmbackup:tr:$uid",
                        createdAt = normalizeIsoTimestamp(created, nowIso),
                        updatedAt = normalizeIsoTimestamp(modified, nowIso),
                    )
                )
            }
        }

        return ParsedMmBackup(
            defaultCurrency = defaultCurrency,
            currencies = currenciesByCode.values.toList(),
            exchangeRates = exchangeRates,
            accounts = accountEntities,
            customCategories = customCategoryEntities,
            transactions = transactions,
            expenseCount = expenseCount,
            incomeCount = incomeCount,
            adjustmentCount = adjustmentCount,
            transferCount = transferCount,
            earliestDate = earliestDate,
            latestDate = latestDate,
        )
    }

    private fun readDefaultCurrency(sqlite: SQLiteDatabase): String {
        return runCatching {
            sqlite.rawQuery(
                "SELECT value FROM syncable_settings WHERE uid = 'defaultCurrencyCode' AND COALESCE(isRemoved, 0) = 0 LIMIT 1",
                null,
            ).use { c ->
                if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
            }
        }.getOrNull() ?: CurrencyCode.KZT
    }

    private fun readAccounts(sqlite: SQLiteDatabase): List<RawAccount> {
        val list = mutableListOf<RawAccount>()
        sqlite.rawQuery(
            """
            SELECT uid, created, modified, title, icon, color, currencyCode,
                   COALESCE(ignoreInBalance, 0), COALESCE(isActive, 1),
                   COALESCE(isArchived, 0), COALESCE(position, 0)
            FROM account
            WHERE COALESCE(isRemoved, 0) = 0
            ORDER BY COALESCE(position, 0) ASC, title ASC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val uid = c.getString(0) ?: continue
                list.add(
                    RawAccount(
                        uid = uid,
                        created = c.getString(1),
                        modified = c.getString(2),
                        title = c.getString(3).orEmpty(),
                        icon = c.getString(4).orEmpty(),
                        color = if (c.isNull(5)) null else c.getLong(5),
                        currencyCode = c.getString(6)?.takeIf { it.isNotBlank() } ?: CurrencyCode.KZT,
                        ignoreInBalance = c.getInt(7),
                        isActive = c.getInt(8),
                        isArchived = c.getInt(9),
                        position = c.getInt(10),
                    )
                )
            }
        }
        return list
    }

    private fun readCategories(sqlite: SQLiteDatabase): List<RawCategory> {
        val list = mutableListOf<RawCategory>()
        sqlite.rawQuery(
            """
            SELECT uid, created, modified, title, type, icon, color,
                   COALESCE(isArchived, 0), COALESCE(position, 0)
            FROM category
            WHERE COALESCE(isRemoved, 0) = 0
            ORDER BY type ASC, COALESCE(position, 0) ASC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val uid = c.getString(0) ?: continue
                list.add(
                    RawCategory(
                        uid = uid,
                        created = c.getString(1),
                        modified = c.getString(2),
                        title = c.getString(3).orEmpty(),
                        type = c.getString(4) ?: "Expense",
                        icon = c.getString(5).orEmpty(),
                        color = if (c.isNull(6)) null else c.getLong(6),
                        isArchived = c.getInt(7),
                        position = c.getInt(8),
                    )
                )
            }
        }
        return list
    }

    private fun readExchangeRates(
        sqlite: SQLiteDatabase,
        defaultCurrency: String,
        registerCurrency: (String?) -> String,
        nowIso: String,
    ): List<ExchangeRateRecord> {
        val byKey = LinkedHashMap<Triple<String, String, String>, ExchangeRateRecord>()
        runCatching {
            sqlite.rawQuery(
                "SELECT fromCurrencyCode, toCurrencyCode, modified, CAST(value AS TEXT) FROM rates",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    val rawFrom = c.getString(0) ?: continue
                    val rawTo = c.getString(1) ?: continue
                    val modified = c.getString(2)
                    val valueStr = c.getString(3) ?: continue
                    val rateDecimal = valueStr.toBigDecimalOrNull() ?: continue
                    if (rateDecimal <= BigDecimal.ZERO) continue

                    val fromCode = registerCurrency(rawFrom)
                    val toCode = registerCurrency(rawTo)
                    if (fromCode == toCode) continue

                    val effectiveDate = modified?.takeIf { it.length >= 10 }?.substring(0, 10)
                        ?: DateFormatting.formatLocalDate(DateFormatting.todayUtc())
                    val updatedAt = normalizeIsoTimestamp(modified, nowIso)

                    // Invert sub-unit rates from base currency (e.g. KZT -> BTC = 4.44e-8)
                    // into quote -> base (BTC -> KZT) so rateMicros keeps full precision.
                    val shouldInvert = (fromCode == defaultCurrency && rateDecimal < BigDecimal.ONE) ||
                        rateDecimal < SMALL_RATE_THRESHOLD

                    val finalBase: String
                    val finalQuote: String
                    val finalRateDecimal: BigDecimal
                    if (shouldInvert) {
                        finalBase = toCode
                        finalQuote = fromCode
                        finalRateDecimal = BigDecimal.ONE.divide(rateDecimal, 6, RoundingMode.HALF_EVEN)
                    } else {
                        finalBase = fromCode
                        finalQuote = toCode
                        finalRateDecimal = rateDecimal
                    }

                    val micros = runCatching {
                        finalRateDecimal.movePointRight(6).setScale(0, RoundingMode.HALF_EVEN).longValueExact()
                    }.getOrNull() ?: continue
                    if (micros <= 0L) continue

                    val key = Triple(finalBase, finalQuote, effectiveDate)
                    val existing = byKey[key]
                    if (existing == null || updatedAt > existing.updatedAt) {
                        byKey[key] = ExchangeRateRecord(
                            baseCurrency = finalBase,
                            quoteCurrency = finalQuote,
                            rateMicros = micros,
                            effectiveDate = effectiveDate,
                            source = RateSource.INFERRED,
                            updatedAt = updatedAt,
                        )
                    }
                }
            }
        }
        return byKey.values.toList()
    }

    private fun computeFxRateMicros(
        amountMinor: Long,
        fromCurrency: String,
        fromExp: Int,
        baseAmountMinor: Long,
        baseCurrency: String,
        baseExp: Int,
    ): Long {
        if (fromCurrency == baseCurrency) return FxConverter.MICROS_SCALE_LONG
        if (amountMinor <= 0L || baseAmountMinor <= 0L) return FxConverter.MICROS_SCALE_LONG
        val fromMajor = BigDecimal.valueOf(amountMinor, fromExp.coerceIn(0, 8))
        val baseMajor = BigDecimal.valueOf(baseAmountMinor, baseExp.coerceIn(0, 8))
        if (fromMajor.compareTo(BigDecimal.ZERO) == 0) return FxConverter.MICROS_SCALE_LONG
        return runCatching {
            baseMajor.divide(fromMajor, 6, RoundingMode.HALF_EVEN)
                .movePointRight(6)
                .setScale(0, RoundingMode.HALF_EVEN)
                .longValueExact()
                .coerceAtLeast(1L)
        }.getOrDefault(FxConverter.MICROS_SCALE_LONG)
    }

    private fun resolveOccurredAtIso(dateStr: String?, createdIso: String?, fallbackIso: String): String {
        val cleanDate = dateStr?.trim()?.takeIf { it.length >= 10 }?.substring(0, 10)
        val cleanCreated = createdIso?.trim()?.takeIf { it.length >= 19 }
        if (cleanDate != null && cleanCreated != null && cleanCreated.startsWith(cleanDate)) {
            return normalizeIsoTimestamp(cleanCreated, fallbackIso)
        }
        if (cleanDate != null) {
            return runCatching { DateFormatting.middayUtcIso(LocalDate.parse(cleanDate)) }
                .getOrDefault(fallbackIso)
        }
        return normalizeIsoTimestamp(cleanCreated, fallbackIso)
    }

    private fun normalizeIsoTimestamp(raw: String?, fallbackIso: String): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.length < 19) return fallbackIso
        // Strip sub-second fractional digits to keep clean ISO-8601 UTC format consistent with DateFormatting
        val core = trimmed.substring(0, 19).replace(' ', 'T')
        return "${core}Z"
    }

    private fun normalizeCurrencyCode(raw: String): String {
        val trimmed = raw.trim()
        val stripped = if (trimmed.startsWith("ct:", ignoreCase = true)) {
            trimmed.substring(3)
        } else {
            trimmed
        }
        return stripped.uppercase(Locale.ROOT).ifBlank { CurrencyCode.KZT }
    }

    private fun buildCurrencyRecord(rawCode: String, normalizedCode: String): CurrencyRecord {
        val known = CurrencyCode.recordFor(normalizedCode)
        if (rawCode.startsWith("ct:", ignoreCase = true) && known.minorUnitExponent != 8) {
            return known.copy(minorUnitExponent = 8)
        }
        return known
    }

    private fun inferBankProvider(title: String, icon: String): BankProvider {
        val lower = title.lowercase(Locale.ROOT)
        return when {
            lower.contains("kaspi") || lower.contains("каспи") -> BankProvider.KASPI
            lower.contains("freedom") || lower.contains("фридом") -> BankProvider.FREEDOM
            lower.contains("halyk") || lower.contains("халык") -> BankProvider.HALYK
            icon == "cash" || lower.contains("cash") || lower.contains("налич") || lower.contains("现金") ->
                BankProvider.NONE
            else -> BankProvider.OTHER
        }
    }

    private fun inferAccountType(title: String, icon: String): AccountType {
        val lower = title.lowercase(Locale.ROOT)
        return when {
            icon == "cash" || lower.contains("cash") || lower.contains("налич") || lower.contains("现金") ->
                AccountType.CASH
            icon == "piggy_bank" || icon == "deposit" ||
                lower.contains("deposit") || lower.contains("депозит") || lower.contains("kopilka") ->
                AccountType.SAVINGS
            icon in CRYPTO_OR_INVEST_ICONS ||
                lower.contains("invest") || lower.contains("broker") ||
                lower.contains("bitcoin") || lower.contains("ethereum") ||
                lower.contains("binance") || lower.contains("house") ->
                AccountType.INVESTMENT
            else -> AccountType.DEBIT_CARD
        }
    }

    private fun mapAccountIcon(icon: String, type: AccountType): String = when (type) {
        AccountType.CASH -> "account_balance_wallet"
        AccountType.SAVINGS, AccountType.DEPOSIT -> "savings"
        AccountType.INVESTMENT -> "trending_up"
        AccountType.CRYPTO -> "currency_bitcoin"
        AccountType.REAL_ESTATE -> "home"
        AccountType.VEHICLE -> "directions_car"
        AccountType.CREDIT_CARD -> "credit_card"
        AccountType.DEBIT_CARD -> if (icon == "bank") "account_balance" else "credit_card"
    }

    private fun mapCategoryIcon(icon: String, kind: String): String = when (icon.lowercase(Locale.ROOT)) {
        "products", "basket" -> "shopping_cart"
        "cafe" -> "restaurant"
        "transport" -> "directions_car"
        "home", "rent", "brush", "washer" -> "home"
        "clothes", "sale", "purse" -> "shopping_bag"
        "heart", "pills", "dentistry" -> "medical_services"
        "console", "games" -> "movie"
        "web", "bill" -> "autorenew"
        "travels" -> "flight"
        "education", "book" -> "school"
        "sport", "sneakers" -> "spa"
        "prepaid" -> "payments"
        "electronics", "penalty2" -> "work"
        "present", "charity", "return" -> "redeem"
        "investing", "investments" -> "trending_up"
        "bank" -> "account_balance"
        else -> if (kind == CategoryKind.INCOME.dbValue) "account_balance_wallet" else "category"
    }

    private fun argbLongToHex(argb: Long?, fallback: String): String {
        if (argb == null) return fallback
        val rgb = argb and 0xFFFFFFL
        return String.format(Locale.US, "#%06X", rgb)
    }

    private fun accountIdFor(uid: String): String = "mm_acc_$uid"

    private fun categoryIdFor(uid: String): String = "mm_cat_$uid"

    private fun findZipOffset(bytes: ByteArray): Int {
        val maxSearch = minOf(bytes.size - 4, MAX_ZIP_HEADER_SCAN)
        for (i in 0..maxSearch) {
            if (bytes[i] == 0x50.toByte() &&
                bytes[i + 1] == 0x4B.toByte() &&
                bytes[i + 2] == 0x03.toByte() &&
                bytes[i + 3] == 0x04.toByte()
            ) {
                return i
            }
        }
        return -1
    }

    private fun readFully(stream: java.io.InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val n = stream.read(buffer, total, buffer.size - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private data class RawAccount(
        val uid: String,
        val created: String?,
        val modified: String?,
        val title: String,
        val icon: String,
        val color: Long?,
        val currencyCode: String,
        val ignoreInBalance: Int,
        val isActive: Int,
        val isArchived: Int,
        val position: Int,
    )

    private data class RawCategory(
        val uid: String,
        val created: String?,
        val modified: String?,
        val title: String,
        val type: String,
        val icon: String,
        val color: Long?,
        val isArchived: Int,
        val position: Int,
    )

    private data class ParsedMmBackup(
        val defaultCurrency: String,
        val currencies: List<CurrencyRecord>,
        val exchangeRates: List<ExchangeRateRecord>,
        val accounts: List<AccountEntity>,
        val customCategories: List<CategoryEntity>,
        val transactions: List<TransactionEntity>,
        val expenseCount: Int,
        val incomeCount: Int,
        val adjustmentCount: Int,
        val transferCount: Int,
        val earliestDate: String?,
        val latestDate: String?,
    )

    companion object {
        private const val MAX_ZIP_HEADER_SCAN = 64
        private const val MAX_EXTRACTED_DB_BYTES = 256L * 1024L * 1024L
        private const val BATCH_INSERT_SIZE = 500
        private val SMALL_RATE_THRESHOLD = BigDecimal("0.001")
        private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

        private val CRYPTO_OR_INVEST_ICONS = setOf("investments", "bitcoin", "ethereum", "binance_coin")

        private val DEFAULT_CATEGORY_SYSTEM_MAP = mapOf(
            "DefaultHealth" to SystemCategoryIds.HEALTH,
            "DefaultLeisure" to SystemCategoryIds.ENTERTAINMENT,
            "DefaultHome" to SystemCategoryIds.HOUSING,
            "DefaultCafe" to SystemCategoryIds.DINING,
            "DefaultEducation" to SystemCategoryIds.EDUCATION,
            "DefaultProducts" to SystemCategoryIds.GROCERIES,
            "DefaultTransport" to SystemCategoryIds.TRANSPORT,
            "other_expense" to SystemCategoryIds.OTHER_EXPENSE,
            "DefaultSalary" to SystemCategoryIds.SALARY,
            "DefaultPercents" to SystemCategoryIds.INVESTMENTS,
            "other_income" to SystemCategoryIds.OTHER_INCOME,
        )

        private val DEFAULT_CATEGORY_FALLBACK_NAMES = mapOf(
            "DefaultPresents" to "Gifts & Presents",
            "DefaultFamily" to "Family",
            "DefaultSport" to "Sport",
            "DefaultPresent" to "Gifts",
        )
    }
}
