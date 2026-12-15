package com.moneymanager.core.services

import androidx.room.withTransaction
import com.moneymanager.core.domain.AccountAssetMetadata
import com.moneymanager.core.domain.AccountRecord
import com.moneymanager.core.domain.AccountType
import com.moneymanager.core.domain.AccountWithBalance
import com.moneymanager.core.domain.AppSettingKeys
import com.moneymanager.core.domain.BankProvider
import com.moneymanager.core.domain.CreditCardDetailsRecord
import com.moneymanager.core.domain.CurrencyCode
import com.moneymanager.core.domain.DateFormatting
import com.moneymanager.core.domain.ImportSource
import com.moneymanager.core.domain.TransactionStatus
import com.moneymanager.core.domain.TransactionType
import com.moneymanager.core.persistence.AppSettingEntity
import com.moneymanager.core.persistence.MoneyManagerDatabase
import com.moneymanager.core.persistence.TransactionEntity
import com.moneymanager.core.persistence.toDomain
import com.moneymanager.core.persistence.toEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

class AccountService(
    private val db: MoneyManagerDatabase,
    private val fxConverter: FxConverter = FxConverter(db),
) {
    private val metadataJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun observeAssetMetadataMap(): Flow<Map<String, AccountAssetMetadata>> {
        return db.appSettingDao().observeValue(AppSettingKeys.ACCOUNT_ASSET_METADATA_JSON).map { raw ->
            decodeAssetMetadataMap(raw)
        }
    }

    suspend fun getAssetMetadataMap(): Map<String, AccountAssetMetadata> {
        val raw = db.appSettingDao().getValue(AppSettingKeys.ACCOUNT_ASSET_METADATA_JSON)
        return decodeAssetMetadataMap(raw)
    }

    suspend fun saveAssetMetadata(metadata: AccountAssetMetadata) {
        val current = getAssetMetadataMap().toMutableMap()
        val hasMeaningfulData = metadata.depositTermMonths != null ||
            metadata.isNonWithdrawable ||
            (metadata.hasLoan && metadata.loanRemainingMinor > 0L) ||
            metadata.loanTermMonths != null
        if (hasMeaningfulData) {
            current[metadata.accountId] = metadata
        } else {
            current.remove(metadata.accountId)
        }
        val encoded = metadataJson.encodeToString(current)
        db.appSettingDao().upsert(
            AppSettingEntity(
                key = AppSettingKeys.ACCOUNT_ASSET_METADATA_JSON,
                value = encoded,
                updatedAt = DateFormatting.nowUtcIso(),
            )
        )
    }

    private fun decodeAssetMetadataMap(raw: String?): Map<String, AccountAssetMetadata> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            metadataJson.decodeFromString<Map<String, AccountAssetMetadata>>(raw)
        }.getOrDefault(emptyMap())
    }

    fun observeActiveAccountsWithBalances(): Flow<List<AccountWithBalance>> {
        return combine(
            db.accountDao().observeActive(),
            db.accountDao().observeBalances(),
            db.accountDao().observeAllCreditCardDetails(),
        ) { accounts, balances, ccDetails ->
            val balanceById = balances.associateBy { it.accountId }
            val ccById = ccDetails.associateBy { it.accountId }
            accounts.map { entity ->
                AccountWithBalance(
                    account = entity.toDomain(),
                    currentBalanceMinor = balanceById[entity.id]?.currentBalanceMinor ?: entity.openingBalanceMinor,
                    creditCardDetails = ccById[entity.id]?.toDomain(),
                )
            }
        }
    }

    suspend fun getAccountsWithBalances(includeArchived: Boolean = false): List<AccountWithBalance> {
        val accounts = db.accountDao().getAll()
            .filter { includeArchived || it.isArchived == 0 }
        val balanceById = db.accountDao().getAllBalances().associateBy { it.accountId }
        val ccById = db.accountDao().getAllCreditCardDetails().associateBy { it.accountId }
        return accounts.map { entity ->
            AccountWithBalance(
                account = entity.toDomain(),
                currentBalanceMinor = balanceById[entity.id]?.currentBalanceMinor ?: entity.openingBalanceMinor,
                creditCardDetails = ccById[entity.id]?.toDomain(),
            )
        }
    }

    suspend fun getAccountWithBalance(accountId: String): AccountWithBalance? {
        val entity = db.accountDao().getById(accountId) ?: return null
        val balance = db.accountDao().getBalanceByAccountId(accountId)?.currentBalanceMinor ?: entity.openingBalanceMinor
        val cc = db.accountDao().getCreditCardDetails(accountId)?.toDomain()
        return AccountWithBalance(entity.toDomain(), balance, cc)
    }

    suspend fun createAccount(
        name: String,
        type: AccountType,
        bankProvider: BankProvider,
        currencyCode: String,
        openingBalanceMinor: Long = 0L,
        lastFourDigits: String? = null,
        walletCardAlias: String? = null,
        includeInNetWorth: Boolean = true,
        creditCardDetails: CreditCardDetailsRecord? = null,
        assetMetadata: AccountAssetMetadata? = null,
    ): AccountRecord {
        require(name.isNotBlank()) { "Account name cannot be blank" }
        val nowIso = DateFormatting.nowUtcIso()
        val id = UUID.randomUUID().toString()
        val existingCount = db.accountDao().getAll().size
        val icon = defaultIconForType(type)
        val colorHex = defaultColorForType(type, bankProvider)
        val record = AccountRecord(
            id = id,
            name = name.trim(),
            type = type,
            bankProvider = bankProvider,
            currencyCode = currencyCode,
            openingBalanceMinor = openingBalanceMinor,
            iconName = icon,
            colorHex = colorHex,
            lastFourDigits = lastFourDigits?.filter { it.isDigit() }?.takeLast(4)?.ifBlank { null },
            walletCardAlias = walletCardAlias?.trim()?.ifBlank { null },
            includeInNetWorth = includeInNetWorth,
            isArchived = false,
            sortOrder = existingCount,
            createdAt = nowIso,
            updatedAt = nowIso,
        )
        db.withTransaction {
            db.currencyDao().upsertAll(listOf(CurrencyCode.recordFor(currencyCode).toEntity()))
            db.accountDao().insert(record.toEntity())
            if (type == AccountType.CREDIT_CARD && creditCardDetails != null) {
                db.accountDao().upsertCreditCardDetails(creditCardDetails.copy(accountId = id).toEntity())
            }
        }
        if (assetMetadata != null) {
            saveAssetMetadata(assetMetadata.copy(accountId = id))
        }
        return record
    }

    suspend fun updateAccount(
        account: AccountRecord,
        creditCardDetails: CreditCardDetailsRecord? = null,
    ) {
        val updated = account.copy(updatedAt = DateFormatting.nowUtcIso())
        db.withTransaction {
            db.accountDao().update(updated.toEntity())
            if (updated.type == AccountType.CREDIT_CARD && creditCardDetails != null) {
                db.accountDao().upsertCreditCardDetails(creditCardDetails.copy(accountId = updated.id).toEntity())
            }
        }
    }

    suspend fun updateAccountType(accountId: String, type: AccountType) {
        db.accountDao().updateType(
            accountId = accountId,
            type = type.dbValue,
            iconName = defaultIconForType(type),
            updatedAt = DateFormatting.nowUtcIso(),
        )
    }

    suspend fun renameAccount(accountId: String, newName: String) {
        val trimmed = newName.trim()
        require(trimmed.isNotBlank()) { "Account name cannot be blank" }
        val existing = db.accountDao().getById(accountId)?.toDomain()
            ?: throw IllegalArgumentException("Account not found: $accountId")
        val inferredBank = inferBankProvider(trimmed, existing.type)
        val colorHex = defaultColorForType(existing.type, inferredBank)
        val updated = existing.copy(
            name = trimmed,
            bankProvider = inferredBank,
            colorHex = colorHex,
            updatedAt = DateFormatting.nowUtcIso(),
        )
        db.accountDao().update(updated.toEntity())
    }

    suspend fun archiveAccount(accountId: String, archived: Boolean = true) {
        db.accountDao().setArchived(accountId, if (archived) 1 else 0, DateFormatting.nowUtcIso())
    }

    /**
     * Manual balance editing rule:
     * - By default (`recordInHistory = false`): computes `delta = targetMinor - currentBalanceMinor`
     *   and shifts `accounts.opening_balance_minor += delta` without adding a transaction to the feed.
     * - When `recordInHistory = true`: creates an `adjustment_in` or `adjustment_out` transaction
     *   (excluded from income/expense charts).
     */
    suspend fun setManualBalance(
        accountId: String,
        targetBalanceMinor: Long,
        recordInHistory: Boolean = false,
        note: String? = null,
    ): Long {
        val nowIso = DateFormatting.nowUtcIso()
        return db.withTransaction {
            val account = db.accountDao().getById(accountId)
                ?: throw IllegalArgumentException("Account not found: $accountId")
            val currentBalance = db.accountDao().getBalanceByAccountId(accountId)?.currentBalanceMinor
                ?: account.openingBalanceMinor
            val delta = Math.subtractExact(targetBalanceMinor, currentBalance)
            if (delta == 0L) return@withTransaction 0L

            if (!recordInHistory) {
                val newOpening = Math.addExact(account.openingBalanceMinor, delta)
                db.accountDao().updateOpeningBalance(accountId, newOpening, nowIso)
            } else {
                val absDelta = kotlin.math.abs(delta)
                val baseCurrency = db.appSettingDao().getValue(AppSettingKeys.BASE_CURRENCY) ?: CurrencyCode.KZT
                val fx = fxConverter.convert(absDelta, account.currencyCode, baseCurrency)
                val type = if (delta > 0L) TransactionType.ADJUSTMENT_IN else TransactionType.ADJUSTMENT_OUT
                db.transactionDao().insert(
                    TransactionEntity(
                        id = UUID.randomUUID().toString(),
                        type = type.dbValue,
                        status = TransactionStatus.POSTED.dbValue,
                        accountId = accountId,
                        amountMinor = absDelta,
                        currencyCode = account.currencyCode,
                        baseCurrencyCode = baseCurrency,
                        baseAmountMinor = fx.convertedMinor,
                        fxRateMicros = fx.rateMicros,
                        merchant = "Balance Adjustment",
                        rawMerchant = "Balance Adjustment",
                        note = note,
                        occurredAt = nowIso,
                        source = ImportSource.MANUAL.dbValue,
                        createdAt = nowIso,
                        updatedAt = nowIso,
                    )
                )
            }
            delta
        }
    }

    companion object {
        fun defaultIconForType(type: AccountType): String = when (type) {
            AccountType.CASH -> "payments"
            AccountType.DEBIT_CARD -> "credit_card"
            AccountType.CREDIT_CARD -> "credit_score"
            AccountType.SAVINGS, AccountType.DEPOSIT -> "savings"
            AccountType.INVESTMENT -> "trending_up"
            AccountType.CRYPTO -> "currency_bitcoin"
            AccountType.REAL_ESTATE -> "home"
            AccountType.VEHICLE -> "directions_car"
        }

        fun defaultColorForType(type: AccountType, bankProvider: BankProvider): String = when (type) {
            AccountType.CASH -> BankProvider.NONE.brandColorHex
            AccountType.CRYPTO -> "#F7931A"
            AccountType.REAL_ESTATE -> "#5E5CE6"
            AccountType.VEHICLE -> "#FF9F0A"
            AccountType.INVESTMENT -> "#32ADE6"
            else -> bankProvider.brandColorHex
        }

        fun inferBankProvider(name: String, type: AccountType): BankProvider {
            if (type in setOf(AccountType.CASH, AccountType.CRYPTO, AccountType.REAL_ESTATE, AccountType.VEHICLE)) {
                return BankProvider.NONE
            }
            val lower = name.lowercase()
            return when {
                lower.contains("kaspi") || lower.contains("каспи") -> BankProvider.KASPI
                lower.contains("freedom") || lower.contains("фридом") -> BankProvider.FREEDOM
                lower.contains("halyk") || lower.contains("халык") -> BankProvider.HALYK
                else -> BankProvider.OTHER
            }
        }
    }
}
