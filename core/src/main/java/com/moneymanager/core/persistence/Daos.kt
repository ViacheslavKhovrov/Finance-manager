package com.moneymanager.core.persistence

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface CurrencyDao {
    @Query("SELECT * FROM currencies ORDER BY code ASC")
    fun observeAll(): Flow<List<CurrencyEntity>>

    @Query("SELECT * FROM currencies ORDER BY code ASC")
    suspend fun getAll(): List<CurrencyEntity>

    @Query("SELECT * FROM currencies WHERE code = :code")
    suspend fun getByCode(code: String): CurrencyEntity?

    @Upsert
    suspend fun upsertAll(currencies: List<CurrencyEntity>)
}

@Dao
interface ExchangeRateDao {
    @Query("SELECT * FROM exchange_rates ORDER BY effective_date DESC, base_currency ASC")
    fun observeAll(): Flow<List<ExchangeRateEntity>>

    @Query("SELECT * FROM exchange_rates ORDER BY effective_date DESC")
    suspend fun getAll(): List<ExchangeRateEntity>

    @Query(
        """
        SELECT * FROM exchange_rates
        WHERE base_currency = :baseCurrency AND quote_currency = :quoteCurrency
        ORDER BY effective_date DESC
        LIMIT 1
        """
    )
    suspend fun getLatestRate(baseCurrency: String, quoteCurrency: String): ExchangeRateEntity?

    @Upsert
    suspend fun upsert(rate: ExchangeRateEntity)

    @Upsert
    suspend fun upsertAll(rates: List<ExchangeRateEntity>)
}

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE is_archived = 0 ORDER BY sort_order ASC, name ASC")
    fun observeActive(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY is_archived ASC, sort_order ASC, name ASC")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY sort_order ASC, name ASC")
    suspend fun getAll(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getById(id: String): AccountEntity?

    @Query("SELECT * FROM v_account_balances")
    fun observeBalances(): Flow<List<AccountBalanceView>>

    @Query("SELECT * FROM v_account_balances")
    suspend fun getAllBalances(): List<AccountBalanceView>

    @Query("SELECT * FROM v_account_balances WHERE account_id = :accountId")
    suspend fun getBalanceByAccountId(accountId: String): AccountBalanceView?

    @Query("SELECT * FROM credit_card_details")
    fun observeAllCreditCardDetails(): Flow<List<CreditCardDetailsEntity>>

    @Query("SELECT * FROM credit_card_details")
    suspend fun getAllCreditCardDetails(): List<CreditCardDetailsEntity>

    @Query("SELECT * FROM credit_card_details WHERE account_id = :accountId")
    suspend fun getCreditCardDetails(accountId: String): CreditCardDetailsEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(account: AccountEntity)

    @Upsert
    suspend fun upsert(account: AccountEntity)

    @Update
    suspend fun update(account: AccountEntity)

    @Query("UPDATE accounts SET opening_balance_minor = :openingBalanceMinor, updated_at = :updatedAt WHERE id = :accountId")
    suspend fun updateOpeningBalance(accountId: String, openingBalanceMinor: Long, updatedAt: String)

    @Query("UPDATE accounts SET type = :type, icon_name = :iconName, updated_at = :updatedAt WHERE id = :accountId")
    suspend fun updateType(accountId: String, type: String, iconName: String, updatedAt: String)

    @Query("UPDATE accounts SET is_archived = :isArchived, updated_at = :updatedAt WHERE id = :accountId")
    suspend fun setArchived(accountId: String, isArchived: Int, updatedAt: String)

    @Upsert
    suspend fun upsertCreditCardDetails(details: CreditCardDetailsEntity)

    @Query("DELETE FROM credit_card_details WHERE account_id = :accountId")
    suspend fun deleteCreditCardDetails(accountId: String)

    @Query("DELETE FROM accounts")
    suspend fun deleteAllAccounts()
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories WHERE is_archived = 0 ORDER BY kind ASC, sort_order ASC, name ASC")
    fun observeActive(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY kind ASC, sort_order ASC, name ASC")
    suspend fun getAll(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun getById(id: String): CategoryEntity?

    @Upsert
    suspend fun upsert(category: CategoryEntity)

    @Upsert
    suspend fun upsertAll(categories: List<CategoryEntity>)

    @Query("DELETE FROM categories WHERE is_system = 0")
    suspend fun deleteNonSystem()
}

@Dao
interface TagDao {
    @Query("SELECT * FROM tags ORDER BY name ASC")
    fun observeAll(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tags ORDER BY name ASC")
    suspend fun getAll(): List<TagEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(tag: TagEntity)

    @Upsert
    suspend fun upsertAll(tags: List<TagEntity>)

    @Query("DELETE FROM tags WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM tags")
    suspend fun deleteAll()
}

@Dao
interface DebtDao {
    @Query("SELECT * FROM debts ORDER BY status ASC, due_date ASC, counterparty_name ASC")
    fun observeAll(): Flow<List<DebtEntity>>

    @Query("SELECT * FROM debts ORDER BY status ASC, due_date ASC")
    suspend fun getAll(): List<DebtEntity>

    @Query("SELECT * FROM debts WHERE id = :id")
    suspend fun getById(id: String): DebtEntity?

    @Query("SELECT * FROM v_debt_balances")
    fun observeBalances(): Flow<List<DebtBalanceView>>

    @Query("SELECT * FROM v_debt_balances")
    suspend fun getAllBalances(): List<DebtBalanceView>

    @Query("SELECT * FROM v_debt_balances WHERE debt_id = :debtId")
    suspend fun getBalanceById(debtId: String): DebtBalanceView?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(debt: DebtEntity)

    @Upsert
    suspend fun upsert(debt: DebtEntity)

    @Update
    suspend fun update(debt: DebtEntity)

    @Query("UPDATE debts SET status = :status, updated_at = :updatedAt WHERE id = :debtId")
    suspend fun updateStatus(debtId: String, status: String, updatedAt: String)

    @Query("DELETE FROM debts WHERE id = :debtId")
    suspend fun deleteById(debtId: String)

    @Query("DELETE FROM debts")
    suspend fun deleteAll()
}

@Dao
interface RecurringRuleDao {
    @Query("SELECT * FROM recurring_rules ORDER BY is_active DESC, next_due_date ASC")
    fun observeAll(): Flow<List<RecurringRuleEntity>>

    @Query("SELECT * FROM recurring_rules WHERE is_active = 1 ORDER BY next_due_date ASC")
    fun observeActive(): Flow<List<RecurringRuleEntity>>

    @Query("SELECT * FROM recurring_rules ORDER BY next_due_date ASC")
    suspend fun getAll(): List<RecurringRuleEntity>

    @Query("SELECT * FROM recurring_rules WHERE id = :id")
    suspend fun getById(id: String): RecurringRuleEntity?

    @Query("SELECT * FROM recurring_rules WHERE debt_id = :debtId LIMIT 1")
    suspend fun getByDebtId(debtId: String): RecurringRuleEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(rule: RecurringRuleEntity)

    @Upsert
    suspend fun upsert(rule: RecurringRuleEntity)

    @Update
    suspend fun update(rule: RecurringRuleEntity)

    @Query("DELETE FROM recurring_rules WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM recurring_rules")
    suspend fun deleteAll()
}

@Dao
interface ImportBatchDao {
    @Query("SELECT * FROM import_batches ORDER BY created_at DESC")
    fun observeAll(): Flow<List<ImportBatchEntity>>

    @Query("SELECT * FROM import_batches ORDER BY created_at DESC")
    suspend fun getAll(): List<ImportBatchEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(batch: ImportBatchEntity)

    @Upsert
    suspend fun upsert(batch: ImportBatchEntity)

    @Query("DELETE FROM import_batches WHERE id = :batchId")
    suspend fun deleteById(batchId: String)

    @Query("DELETE FROM import_batches")
    suspend fun deleteAll()
}

@Dao
interface MerchantRuleDao {
    @Query("SELECT * FROM merchant_rules ORDER BY priority ASC, hit_count DESC")
    fun observeAll(): Flow<List<MerchantRuleEntity>>

    @Query("SELECT * FROM merchant_rules WHERE is_active = 1 ORDER BY priority ASC, hit_count DESC")
    suspend fun getActive(): List<MerchantRuleEntity>

    @Query("SELECT * FROM merchant_rules ORDER BY priority ASC")
    suspend fun getAll(): List<MerchantRuleEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(rule: MerchantRuleEntity)

    @Upsert
    suspend fun upsert(rule: MerchantRuleEntity)

    @Upsert
    suspend fun upsertAll(rules: List<MerchantRuleEntity>)

    @Query("UPDATE merchant_rules SET hit_count = hit_count + 1 WHERE id = :id")
    suspend fun incrementHitCount(id: String)

    @Query("DELETE FROM merchant_rules WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM merchant_rules")
    suspend fun deleteAll()
}

@Dao
interface TransactionDao {
    @Query(
        """
        SELECT * FROM transactions
        WHERE (:accountId IS NULL OR account_id = :accountId OR counter_account_id = :accountId)
          AND (:categoryId IS NULL OR category_id = :categoryId)
          AND (:status IS NULL OR status = :status)
          AND (:type IS NULL OR type = :type)
          AND (:startIso IS NULL OR occurred_at >= :startIso)
          AND (:endIsoExclusive IS NULL OR occurred_at < :endIsoExclusive)
        ORDER BY occurred_at DESC, created_at DESC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun getPage(
        limit: Int,
        offset: Int,
        accountId: String? = null,
        categoryId: String? = null,
        status: String? = null,
        type: String? = null,
        startIso: String? = null,
        endIsoExclusive: String? = null,
    ): List<TransactionEntity>

    @Query(
        """
        SELECT * FROM transactions
        WHERE (:accountId IS NULL OR account_id = :accountId OR counter_account_id = :accountId)
          AND (:status IS NULL OR status = :status)
        ORDER BY occurred_at DESC, created_at DESC
        LIMIT :limit
        """
    )
    fun observeRecent(
        limit: Int = 100,
        accountId: String? = null,
        status: String? = null,
    ): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT t.* FROM transactions t
        JOIN transactions_fts fts ON t.rowid = fts.docid
        WHERE transactions_fts MATCH :ftsQuery
        ORDER BY t.occurred_at DESC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun searchFts(ftsQuery: String, limit: Int = 50, offset: Int = 0): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE status = 'pending_review' ORDER BY occurred_at DESC LIMIT :limit")
    fun observePendingReview(limit: Int = 100): Flow<List<TransactionEntity>>

    @Query("SELECT COUNT(*) FROM transactions WHERE status = 'pending_review'")
    fun observePendingReviewCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM transactions WHERE status = 'pending_review'")
    suspend fun countPendingReview(): Int

    @Query(
        """
        SELECT * FROM transactions
        WHERE status IN ('posted', 'pending_review')
          AND occurred_at >= :startIso AND occurred_at < :endIsoExclusive
        ORDER BY occurred_at DESC
        """
    )
    suspend fun getInDateRange(startIso: String, endIsoExclusive: String): List<TransactionEntity>

    @Query(
        """
        SELECT * FROM transactions
        WHERE status IN ('posted', 'pending_review')
          AND (account_id = :accountId OR counter_account_id = :accountId)
        ORDER BY occurred_at ASC, created_at ASC
        """
    )
    suspend fun getForAccountChronological(accountId: String): List<TransactionEntity>

    @Query(
        """
        SELECT MIN(occurred_at) FROM transactions
        WHERE status IN ('posted', 'pending_review')
        """
    )
    suspend fun getEarliestOccurredAt(): String?

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun getById(id: String): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE import_hash = :importHash LIMIT 1")
    suspend fun getByImportHash(importHash: String): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE account_id = :accountId
          AND amount_minor = :amountMinor
          AND occurred_at >= :windowStartIso
          AND occurred_at <= :windowEndIso
          AND is_reconciled = 0
        ORDER BY occurred_at DESC
        """
    )
    suspend fun findFuzzyCandidates(
        accountId: String,
        amountMinor: Long,
        windowStartIso: String,
        windowEndIso: String,
    ): List<TransactionEntity>

    @Query(
        """
        SELECT * FROM transactions
        WHERE source = 'notification_capture'
          AND type = :type
          AND amount_minor = :amountMinor
          AND currency_code = :currencyCode
          AND occurred_at >= :windowStartIso
          AND occurred_at <= :windowEndIso
        ORDER BY occurred_at DESC
        """
    )
    suspend fun findRecentCapturedNotifications(
        type: String,
        amountMinor: Long,
        currencyCode: String,
        windowStartIso: String,
        windowEndIso: String,
    ): List<TransactionEntity>

    @Query("SELECT * FROM transactions ORDER BY occurred_at DESC LIMIT :limit OFFSET :offset")
    suspend fun getBatchForBackup(limit: Int, offset: Int): List<TransactionEntity>

    @Query("SELECT import_hash FROM transactions WHERE import_hash IS NOT NULL")
    suspend fun getAllImportHashes(): List<String>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(transaction: TransactionEntity)

    @Upsert
    suspend fun upsert(transaction: TransactionEntity)

    @Upsert
    suspend fun upsertAll(transactions: List<TransactionEntity>)

    @Update
    suspend fun update(transaction: TransactionEntity)

    @Query(
        """
        SELECT * FROM transactions
        WHERE category_id IS NULL
          AND type IN ('expense', 'income')
          AND status IN ('posted', 'pending_review')
          AND (:importBatchId IS NULL OR import_batch_id = :importBatchId)
        ORDER BY occurred_at DESC
        """
    )
    suspend fun getUncategorized(importBatchId: String? = null): List<TransactionEntity>

    @Query(
        """
        SELECT COUNT(*) FROM transactions
        WHERE category_id IS NULL
          AND type IN ('expense', 'income')
          AND status IN ('posted', 'pending_review')
        """
    )
    fun observeUncategorizedCount(): Flow<Int>

    @Query(
        """
        UPDATE transactions
        SET category_id = :categoryId, status = 'posted', updated_at = :updatedAt
        WHERE id IN (:ids)
        """
    )
    suspend fun bulkAssignCategory(ids: List<String>, categoryId: String, updatedAt: String): Int

    @Query(
        """
        UPDATE transactions
        SET status = 'posted', updated_at = :updatedAt
        WHERE status = 'pending_review'
          AND category_id IS NOT NULL
        """
    )
    suspend fun promoteCategorizedPendingToPosted(updatedAt: String): Int

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM transactions WHERE import_batch_id = :batchId")
    suspend fun deleteByImportBatchId(batchId: String): Int

    @Query("DELETE FROM transactions")
    suspend fun deleteAll()

    // Splits
    @Query("SELECT * FROM transaction_splits WHERE transaction_id = :transactionId")
    suspend fun getSplitsForTransaction(transactionId: String): List<TransactionSplitEntity>

    @Query("SELECT * FROM transaction_splits WHERE transaction_id IN (:transactionIds)")
    suspend fun getSplitsForTransactions(transactionIds: List<String>): List<TransactionSplitEntity>

    @Query("SELECT * FROM transaction_splits")
    suspend fun getAllSplits(): List<TransactionSplitEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSplits(splits: List<TransactionSplitEntity>)

    @Upsert
    suspend fun upsertSplits(splits: List<TransactionSplitEntity>)

    @Query("DELETE FROM transaction_splits WHERE transaction_id = :transactionId")
    suspend fun deleteSplitsForTransaction(transactionId: String)

    // Tags
    @Query("SELECT * FROM transaction_tags")
    suspend fun getAllTransactionTags(): List<TransactionTagEntity>

    @Query("SELECT tag_id FROM transaction_tags WHERE transaction_id = :transactionId")
    suspend fun getTagIdsForTransaction(transactionId: String): List<String>

    @Upsert
    suspend fun upsertTransactionTags(tags: List<TransactionTagEntity>)

    @Query("DELETE FROM transaction_tags WHERE transaction_id = :transactionId")
    suspend fun deleteTagsForTransaction(transactionId: String)
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets WHERE is_active = 1 ORDER BY name ASC")
    fun observeActive(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets ORDER BY is_active DESC, name ASC")
    suspend fun getAll(): List<BudgetEntity>

    @Query("SELECT * FROM budgets WHERE id = :id")
    suspend fun getById(id: String): BudgetEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(budget: BudgetEntity)

    @Upsert
    suspend fun upsert(budget: BudgetEntity)

    @Update
    suspend fun update(budget: BudgetEntity)

    @Query("DELETE FROM budgets WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM budgets")
    suspend fun deleteAll()
}

@Dao
interface AppSettingDao {
    @Query("SELECT * FROM app_settings")
    fun observeAll(): Flow<List<AppSettingEntity>>

    @Query("SELECT * FROM app_settings")
    suspend fun getAll(): List<AppSettingEntity>

    @Query("SELECT value FROM app_settings WHERE key = :key")
    suspend fun getValue(key: String): String?

    @Query("SELECT value FROM app_settings WHERE key = :key")
    fun observeValue(key: String): Flow<String?>

    @Upsert
    suspend fun upsert(setting: AppSettingEntity)

    @Upsert
    suspend fun upsertAll(settings: List<AppSettingEntity>)
}
