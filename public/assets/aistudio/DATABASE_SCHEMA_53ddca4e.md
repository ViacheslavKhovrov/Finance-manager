# Money Manager (iOS) — Схема локальной БД (SQLite / GRDB.swift 7+)

> Финальная согласованная версия (с учётом Q1–Q18).
> Проверено по скиллам **`axiom-data`** (`database-schema-auditor`, `grdb-performance-auditor`, `grdb-app-groups`) и **`swift-concurrency`**.
> Статус аудита схемы: **SAFE**.

---

## 1. Архитектурные и GRDB-правила (обязательны при реализации)

1. **Деньги строго в `INTEGER` (`Int64`):** минорные единицы валюты (тиыны/центы/копейки; для JPY — 1:1). Никакого `REAL`/`Float`.
2. **Курсы валют:** `rate_micros` (`INTEGER`, масштаб `1_000_000`) + обязательный исторический снапшот `base_amount_minor` на самой транзакции. Автообновление раз в 24 часа (НБРК + Frankfurter) пишет кэш в `exchange_rates`.
3. **Ручное редактирование баланса (Q5 / Q9):**
   - *Режим по умолчанию:* при вводе пользователем нового баланса `target_minor` вычисляется `delta = target_minor - current_balance_minor`, и обновляется `accounts.opening_balance_minor += delta` — лента операций остаётся идеально чистой.
   - *Опциональный тумблер «Записать в историю»:* создаётся транзакция `adjustment_in` или `adjustment_out` на `abs(delta)` (исключается из графиков расходов/доходов, сохраняет исторический Net Worth).
4. **Баланс и Apple Pay `pending_review` (Q7):** `v_account_balances` включает `status IN ('posted', 'pending_review')`, чтобы оплата по Apple Pay мгновенно обновляла остаток карты. Из баланса исключаются только будущие `scheduled`.
5. **Single-Writer + App Group безопасность (`grdb-app-groups`):**
   - Главное приложение — **единственный владелец** `DatabasePool` (WAL).
   - **WidgetKit** читает только атомарный `widget-snapshot.json` из App Group.
   - **Share Extension** кладёт PDF/CSV в `PendingImports/` и открывает главное приложение.
   - `Configuration.busyMode = .timeout(5)`, `Configuration.observesSuspensionNotifications = true` (`Database.suspendNotification` / `resumeNotification` шлются **только** из `scenePhase == .background` / `.active`, никогда из `.inactive`).
6. **Оптимизация и безопасность (`grdb-performance-auditor` & `axiom-data`):**
   - `PRAGMA optimize=0x10002` на открытии в `prepareDatabase` + `PRAGMA optimize` при уходе в фон.
   - Запрещены `INSERT OR REPLACE` / `.replace` (только `record.upsert(db)` / `ON CONFLICT DO UPDATE`) и `WITHOUT ROWID` на наблюдаемых таблицах.
   - Модели БД — только `struct: Sendable, Codable, FetchableRecord, PersistableRecord`; `databaseSelection` — только computed `static var`.
   - Бэкап `.sqlite` — строго через `dbPool.backup(to:)` / `VACUUM INTO` (опционально шифруется AES-GCM через `CryptoKit`).
   - **Секреты (BYOK AI API-ключи) НИКОГДА не хранятся в SQLite или `UserDefaults`** — только в **iOS Keychain**.
   - Пакетные импорты — в одной `dbPool.write { ... }`; в продакшене `eraseDatabaseOnSchemaChange = false`; никаких безлимитных `fetchAll` на `transactions`.

---

## 2. ER-диаграмма

```mermaid
erDiagram
    currencies ||--o{ accounts : "denominated_in"
    currencies ||--o{ transactions : "currency"
    accounts ||--o| credit_card_details : "extends"
    accounts ||--o{ transactions : "primary_account"
    accounts ||--o{ transactions : "counter_account"
    categories ||--o{ categories : "parent"
    categories ||--o{ transactions : "categorizes"
    categories ||--o{ budgets : "limits"
    categories ||--o{ debts : "installment_category"
    transactions ||--o{ transaction_splits : "splits_into"
    categories ||--o{ transaction_splits : "split_category"
    transactions ||--o{ transaction_tags : "tagged"
    tags ||--o{ transaction_tags : "tag"
    debts ||--o{ transactions : "linked_payments"
    recurring_rules ||--o{ transactions : "generates"
    import_batches ||--o{ transactions : "imported_in"
    accounts ||--o{ merchant_rules : "default_account"
    categories ||--o{ merchant_rules : "default_category"
```

---

## 3. Полный SQL DDL (Миграция `v1_initial`)

```sql
PRAGMA foreign_keys = ON;

-- ============================================================
-- 1. Валюты и локальные курсы обмена (автообновление НБРК / Frankfurter)
-- ============================================================
CREATE TABLE currencies (
    code                TEXT PRIMARY KEY,               -- ISO 4217: 'KZT', 'USD', 'EUR', 'RUB'
    symbol              TEXT NOT NULL,                  -- '₸', '$', '€', '₽'
    name                TEXT NOT NULL,
    minor_unit_exponent INTEGER NOT NULL DEFAULT 2
        CHECK (minor_unit_exponent BETWEEN 0 AND 4)
);

CREATE TABLE exchange_rates (
    base_currency       TEXT NOT NULL REFERENCES currencies(code),
    quote_currency      TEXT NOT NULL REFERENCES currencies(code),
    rate_micros         INTEGER NOT NULL CHECK (rate_micros > 0), -- 1 base = (rate_micros / 1e6) quote
    effective_date      TEXT NOT NULL,                  -- 'YYYY-MM-DD'
    source              TEXT NOT NULL DEFAULT 'manual'
        CHECK (source IN ('manual', 'nbk', 'ecb', 'inferred')),
    updated_at          TEXT NOT NULL,
    PRIMARY KEY (base_currency, quote_currency, effective_date)
);
CREATE INDEX idx_exchange_rates_quote ON exchange_rates(quote_currency);

-- ============================================================
-- 2. Счета и параметры кредитных карт
-- ============================================================
CREATE TABLE accounts (
    id                      TEXT PRIMARY KEY,
    name                    TEXT NOT NULL,
    type                    TEXT NOT NULL
        CHECK (type IN ('cash', 'debit_card', 'credit_card', 'savings', 'investment')),
    bank_provider           TEXT NOT NULL DEFAULT 'none'
        CHECK (bank_provider IN ('none', 'kaspi', 'freedom', 'halyk', 'other')),
    currency_code           TEXT NOT NULL REFERENCES currencies(code),
    opening_balance_minor   INTEGER NOT NULL DEFAULT 0, -- обновляется также при ручном редактировании баланса
    icon_name               TEXT NOT NULL DEFAULT 'creditcard',
    color_hex               TEXT NOT NULL DEFAULT '#0A84FF',
    last_four_digits        TEXT,                       -- '4821' — для авто-матчинга Apple Pay / SMS / PDF
    wallet_card_alias       TEXT,                       -- имя карты в Apple Wallet (напр. 'Kaspi Gold')
    include_in_net_worth    INTEGER NOT NULL DEFAULT 1 CHECK (include_in_net_worth IN (0, 1)),
    is_archived             INTEGER NOT NULL DEFAULT 0 CHECK (is_archived IN (0, 1)),
    sort_order              INTEGER NOT NULL DEFAULT 0,
    created_at              TEXT NOT NULL,
    updated_at              TEXT NOT NULL
);

CREATE INDEX idx_accounts_currency     ON accounts(currency_code);
CREATE INDEX idx_accounts_active_order ON accounts(is_archived, sort_order);

CREATE TABLE credit_card_details (
    account_id              TEXT PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
    credit_limit_minor      INTEGER NOT NULL CHECK (credit_limit_minor >= 0),
    statement_day           INTEGER NOT NULL CHECK (statement_day BETWEEN 1 AND 31),
    payment_due_day         INTEGER NOT NULL CHECK (payment_due_day BETWEEN 1 AND 31),
    grace_period_days       INTEGER NOT NULL DEFAULT 30 CHECK (grace_period_days >= 0),
    apr_bps                 INTEGER NOT NULL DEFAULT 0 CHECK (apr_bps >= 0),
    min_payment_pct_bps     INTEGER NOT NULL DEFAULT 500 CHECK (min_payment_pct_bps BETWEEN 0 AND 10000)
);

-- ============================================================
-- 3. Категории (до 2 уровней) и теги
-- ============================================================
CREATE TABLE categories (
    id              TEXT PRIMARY KEY,
    parent_id       TEXT REFERENCES categories(id) ON DELETE SET NULL,
    name            TEXT NOT NULL,
    kind            TEXT NOT NULL CHECK (kind IN ('expense', 'income')),
    icon_name       TEXT NOT NULL,
    color_hex       TEXT NOT NULL,
    is_system       INTEGER NOT NULL DEFAULT 0 CHECK (is_system IN (0, 1)),
    is_archived     INTEGER NOT NULL DEFAULT 0 CHECK (is_archived IN (0, 1)),
    sort_order      INTEGER NOT NULL DEFAULT 0,
    created_at      TEXT NOT NULL
);

CREATE INDEX idx_categories_parent     ON categories(parent_id) WHERE parent_id IS NOT NULL;
CREATE INDEX idx_categories_kind_order ON categories(kind, is_archived, sort_order);

CREATE TABLE tags (
    id          TEXT PRIMARY KEY,
    name        TEXT NOT NULL UNIQUE COLLATE NOCASE,
    color_hex   TEXT NOT NULL DEFAULT '#8E8E93'
);

-- ============================================================
-- 4. Долги и рассрочки (включая Kaspi Red / 0-0-12)
-- ============================================================
CREATE TABLE debts (
    id                      TEXT PRIMARY KEY,
    counterparty_name       TEXT NOT NULL,              -- 'Алексей', 'Kaspi Рассрочка MacBook'
    kind                    TEXT NOT NULL DEFAULT 'loan'
        CHECK (kind IN ('loan', 'installment')),
    direction               TEXT NOT NULL CHECK (direction IN ('i_owe', 'owed_to_me')),
    currency_code           TEXT NOT NULL REFERENCES currencies(code),
    principal_minor         INTEGER NOT NULL CHECK (principal_minor > 0),
    interest_rate_bps       INTEGER NOT NULL DEFAULT 0 CHECK (interest_rate_bps >= 0),
    -- Поля для рассрочек (Q4 / Q11):
    installments_total      INTEGER CHECK (installments_total IS NULL OR installments_total >= 1),
    monthly_payment_minor   INTEGER CHECK (monthly_payment_minor IS NULL OR monthly_payment_minor > 0),
    category_id             TEXT REFERENCES categories(id) ON DELETE SET NULL, -- категория ежемесячного платежа в бюджете
    start_date              TEXT NOT NULL,              -- 'YYYY-MM-DD'
    due_date                TEXT,                       -- 'YYYY-MM-DD' | NULL
    status                  TEXT NOT NULL DEFAULT 'active'
        CHECK (status IN ('active', 'settled', 'forgiven')),
    note                    TEXT,
    created_at              TEXT NOT NULL,
    updated_at              TEXT NOT NULL
);

CREATE INDEX idx_debts_currency   ON debts(currency_code);
CREATE INDEX idx_debts_category   ON debts(category_id) WHERE category_id IS NOT NULL;
CREATE INDEX idx_debts_status_due ON debts(status, kind, due_date);

-- ============================================================
-- 5. Регулярные платежи, подписки и графики рассрочек
-- ============================================================
CREATE TABLE recurring_rules (
    id                  TEXT PRIMARY KEY,
    title               TEXT NOT NULL,                  -- 'iCloud+ 2TB', 'Kaspi Red платёж'
    type                TEXT NOT NULL CHECK (type IN ('expense', 'income', 'transfer')),
    account_id          TEXT NOT NULL REFERENCES accounts(id),
    counter_account_id  TEXT REFERENCES accounts(id),
    category_id         TEXT REFERENCES categories(id) ON DELETE SET NULL,
    debt_id             TEXT REFERENCES debts(id) ON DELETE CASCADE, -- привязка графика рассрочки к долгу
    amount_minor        INTEGER NOT NULL CHECK (amount_minor > 0),
    currency_code       TEXT NOT NULL REFERENCES currencies(code),
    frequency           TEXT NOT NULL
        CHECK (frequency IN ('daily', 'weekly', 'monthly', 'yearly', 'custom_days')),
    interval_count      INTEGER NOT NULL DEFAULT 1 CHECK (interval_count >= 1),
    day_of_month        INTEGER CHECK (day_of_month BETWEEN 1 AND 31),
    start_date          TEXT NOT NULL,                  -- 'YYYY-MM-DD'
    end_date            TEXT,                           -- 'YYYY-MM-DD' | NULL
    next_due_date       TEXT NOT NULL,                  -- 'YYYY-MM-DD'
    remaining_occurrences INTEGER CHECK (remaining_occurrences IS NULL OR remaining_occurrences >= 0),
    auto_post           INTEGER NOT NULL DEFAULT 0 CHECK (auto_post IN (0, 1)),
    notify_days_before  INTEGER NOT NULL DEFAULT 1 CHECK (notify_days_before >= 0),
    is_subscription     INTEGER NOT NULL DEFAULT 0 CHECK (is_subscription IN (0, 1)),
    is_active           INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
    created_at          TEXT NOT NULL,
    updated_at          TEXT NOT NULL,
    CHECK (
        (type = 'transfer' AND counter_account_id IS NOT NULL AND counter_account_id != account_id)
        OR (type != 'transfer' AND counter_account_id IS NULL)
    )
);

CREATE INDEX idx_recurring_next_due        ON recurring_rules(is_active, next_due_date);
CREATE INDEX idx_recurring_account         ON recurring_rules(account_id);
CREATE INDEX idx_recurring_counter_account ON recurring_rules(counter_account_id) WHERE counter_account_id IS NOT NULL;
CREATE INDEX idx_recurring_category        ON recurring_rules(category_id) WHERE category_id IS NOT NULL;
CREATE INDEX idx_recurring_debt            ON recurring_rules(debt_id) WHERE debt_id IS NOT NULL;
CREATE INDEX idx_recurring_currency        ON recurring_rules(currency_code);

-- ============================================================
-- 6. Батчи импорта и правила автокатегоризации
-- ============================================================
CREATE TABLE import_batches (
    id              TEXT PRIMARY KEY,
    source          TEXT NOT NULL
        CHECK (source IN (
            'apple_pay', 'sms_shortcut', 'ocr',
            'kaspi_pdf', 'freedom_pdf', 'freedom_csv', 'halyk_pdf', 'halyk_csv',
            'monefy_csv', 'zenmoney_csv', 'coinkeeper_csv', 'wallet_csv',
            'generic_csv', 'ofx', 'qif', 'json_backup'
        )),
    file_name       TEXT,
    imported_count  INTEGER NOT NULL DEFAULT 0,
    skipped_count   INTEGER NOT NULL DEFAULT 0,
    merged_count    INTEGER NOT NULL DEFAULT 0,         -- склеено с существующими Apple Pay записями
    created_at      TEXT NOT NULL
);

CREATE TABLE merchant_rules (
    id                  TEXT PRIMARY KEY,
    match_pattern       TEXT NOT NULL,                  -- 'MAGNUM', 'WOLT', 'YANDEX GO', 'STARBUCKS'
    match_type          TEXT NOT NULL DEFAULT 'contains'
        CHECK (match_type IN ('exact', 'contains', 'prefix', 'regex')),
    normalized_merchant TEXT,                           -- красивое имя 'Magnum'
    category_id         TEXT REFERENCES categories(id) ON DELETE SET NULL,
    account_id          TEXT REFERENCES accounts(id) ON DELETE SET NULL,
    priority            INTEGER NOT NULL DEFAULT 100,
    hit_count           INTEGER NOT NULL DEFAULT 0,
    is_active           INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
    created_at          TEXT NOT NULL
);

CREATE INDEX idx_merchant_rules_active   ON merchant_rules(is_active, priority);
CREATE INDEX idx_merchant_rules_category ON merchant_rules(category_id) WHERE category_id IS NOT NULL;
CREATE INDEX idx_merchant_rules_account  ON merchant_rules(account_id) WHERE account_id IS NOT NULL;

-- ============================================================
-- 7. Транзакции (ядро системы)
-- ============================================================
CREATE TABLE transactions (
    id                      TEXT PRIMARY KEY,
    type                    TEXT NOT NULL
        CHECK (type IN ('expense', 'income', 'transfer', 'adjustment_in', 'adjustment_out')),
    status                  TEXT NOT NULL DEFAULT 'posted'
        CHECK (status IN ('posted', 'pending_review', 'scheduled')),

    -- Основной счёт (для transfer — счёт-источник)
    account_id              TEXT NOT NULL REFERENCES accounts(id),
    amount_minor            INTEGER NOT NULL CHECK (amount_minor > 0),
    currency_code           TEXT NOT NULL REFERENCES currencies(code),

    -- Вторая сторона (только для transfer)
    counter_account_id      TEXT REFERENCES accounts(id),
    counter_amount_minor    INTEGER CHECK (counter_amount_minor IS NULL OR counter_amount_minor > 0),
    counter_currency_code   TEXT REFERENCES currencies(code),
    fee_minor               INTEGER NOT NULL DEFAULT 0 CHECK (fee_minor >= 0),

    -- Исторический снапшот в базовой валюте для стабильной аналитики
    base_currency_code      TEXT NOT NULL REFERENCES currencies(code),
    base_amount_minor       INTEGER NOT NULL CHECK (base_amount_minor >= 0),
    fx_rate_micros          INTEGER NOT NULL DEFAULT 1000000 CHECK (fx_rate_micros > 0),

    -- Метаданные
    category_id             TEXT REFERENCES categories(id) ON DELETE SET NULL,
    merchant                TEXT,
    raw_merchant            TEXT,
    note                    TEXT,
    occurred_at             TEXT NOT NULL,              -- ISO-8601 UTC 'YYYY-MM-DDTHH:MM:SSZ'

    -- Связи с долгами/рассрочками, расписаниями и импортом
    debt_id                 TEXT REFERENCES debts(id) ON DELETE SET NULL,
    debt_effect             TEXT
        CHECK (debt_effect IS NULL OR debt_effect IN ('principal_increase', 'repayment', 'interest')),
    recurring_rule_id       TEXT REFERENCES recurring_rules(id) ON DELETE SET NULL,
    import_batch_id         TEXT REFERENCES import_batches(id) ON DELETE SET NULL,
    source                  TEXT NOT NULL DEFAULT 'manual'
        CHECK (source IN (
            'manual', 'apple_pay', 'sms_shortcut', 'ocr', 'recurring',
            'kaspi_pdf', 'freedom_pdf', 'freedom_csv', 'halyk_pdf', 'halyk_csv',
            'monefy_csv', 'zenmoney_csv', 'coinkeeper_csv', 'wallet_csv',
            'generic_csv', 'ofx', 'qif', 'json_backup'
        )),
    is_reconciled           INTEGER NOT NULL DEFAULT 0 CHECK (is_reconciled IN (0, 1)),
    import_hash             TEXT,

    created_at              TEXT NOT NULL,
    updated_at              TEXT NOT NULL,

    CHECK (
        (type = 'transfer' AND counter_account_id IS NOT NULL AND counter_account_id != account_id AND counter_amount_minor IS NOT NULL AND counter_currency_code IS NOT NULL)
        OR
        (type != 'transfer' AND counter_account_id IS NULL AND counter_amount_minor IS NULL AND counter_currency_code IS NULL)
    )
);

-- Проверено: все FK проиндексированы, НЕТ prefix-redundant индексов
CREATE INDEX idx_tx_occurred_at      ON transactions(occurred_at DESC);
CREATE INDEX idx_tx_account_status   ON transactions(account_id, status, occurred_at DESC);
CREATE INDEX idx_tx_counter_account  ON transactions(counter_account_id, status, occurred_at DESC) WHERE counter_account_id IS NOT NULL;
CREATE INDEX idx_tx_category_date    ON transactions(category_id, occurred_at DESC) WHERE category_id IS NOT NULL;
CREATE INDEX idx_tx_status_review    ON transactions(status, occurred_at DESC) WHERE status != 'posted';
CREATE INDEX idx_tx_debt             ON transactions(debt_id) WHERE debt_id IS NOT NULL;
CREATE INDEX idx_tx_recurring_rule   ON transactions(recurring_rule_id) WHERE recurring_rule_id IS NOT NULL;
CREATE INDEX idx_tx_import_batch     ON transactions(import_batch_id) WHERE import_batch_id IS NOT NULL;
CREATE INDEX idx_tx_currency         ON transactions(currency_code);
CREATE INDEX idx_tx_base_currency    ON transactions(base_currency_code);
CREATE INDEX idx_tx_counter_currency ON transactions(counter_currency_code) WHERE counter_currency_code IS NOT NULL;
CREATE UNIQUE INDEX idx_tx_import_hash ON transactions(import_hash) WHERE import_hash IS NOT NULL;

-- ============================================================
-- 7b. Полнотекстовый поиск FTS5 (синхронизируется триггерами)
-- ============================================================
CREATE VIRTUAL TABLE transactions_fts USING fts5(
    merchant,
    raw_merchant,
    note,
    content='transactions',
    content_rowid='rowid',
    tokenize='unicode61 remove_diacritics 2'
);

CREATE TRIGGER trg_tx_fts_insert AFTER INSERT ON transactions BEGIN
    INSERT INTO transactions_fts(rowid, merchant, raw_merchant, note)
    VALUES (new.rowid, COALESCE(new.merchant, ''), COALESCE(new.raw_merchant, ''), COALESCE(new.note, ''));
END;

CREATE TRIGGER trg_tx_fts_delete AFTER DELETE ON transactions BEGIN
    INSERT INTO transactions_fts(transactions_fts, rowid, merchant, raw_merchant, note)
    VALUES ('delete', old.rowid, COALESCE(old.merchant, ''), COALESCE(old.raw_merchant, ''), COALESCE(old.note, ''));
END;

CREATE TRIGGER trg_tx_fts_update AFTER UPDATE OF merchant, raw_merchant, note ON transactions BEGIN
    INSERT INTO transactions_fts(transactions_fts, rowid, merchant, raw_merchant, note)
    VALUES ('delete', old.rowid, COALESCE(old.merchant, ''), COALESCE(old.raw_merchant, ''), COALESCE(old.note, ''));
    INSERT INTO transactions_fts(rowid, merchant, raw_merchant, note)
    VALUES (new.rowid, COALESCE(new.merchant, ''), COALESCE(new.raw_merchant, ''), COALESCE(new.note, ''));
END;

CREATE TABLE transaction_splits (
    id              TEXT PRIMARY KEY,
    transaction_id  TEXT NOT NULL REFERENCES transactions(id) ON DELETE CASCADE,
    category_id     TEXT NOT NULL REFERENCES categories(id),
    amount_minor    INTEGER NOT NULL CHECK (amount_minor > 0),
    note            TEXT
);

CREATE INDEX idx_tx_splits_tx       ON transaction_splits(transaction_id);
CREATE INDEX idx_tx_splits_category ON transaction_splits(category_id);

CREATE TABLE transaction_tags (
    transaction_id  TEXT NOT NULL REFERENCES transactions(id) ON DELETE CASCADE,
    tag_id          TEXT NOT NULL REFERENCES tags(id) ON DELETE CASCADE,
    PRIMARY KEY (transaction_id, tag_id)
);

CREATE INDEX idx_tx_tags_tag ON transaction_tags(tag_id);

-- ============================================================
-- 8. Бюджеты
-- ============================================================
CREATE TABLE budgets (
    id                  TEXT PRIMARY KEY,
    name                TEXT NOT NULL,
    category_id         TEXT REFERENCES categories(id) ON DELETE CASCADE, -- NULL = общий бюджет
    currency_code       TEXT NOT NULL REFERENCES currencies(code),
    limit_minor         INTEGER NOT NULL CHECK (limit_minor > 0),
    period_type         TEXT NOT NULL DEFAULT 'monthly'
        CHECK (period_type IN ('weekly', 'monthly', 'custom')),
    start_date          TEXT NOT NULL,                  -- 'YYYY-MM-DD'
    end_date            TEXT,                           -- только для custom
    rollover_enabled    INTEGER NOT NULL DEFAULT 0 CHECK (rollover_enabled IN (0, 1)),
    alert_threshold_pct INTEGER NOT NULL DEFAULT 80 CHECK (alert_threshold_pct BETWEEN 1 AND 100),
    is_active           INTEGER NOT NULL DEFAULT 1 CHECK (is_active IN (0, 1)),
    created_at          TEXT NOT NULL,
    updated_at          TEXT NOT NULL
);

CREATE INDEX idx_budgets_category ON budgets(category_id) WHERE category_id IS NOT NULL;
CREATE INDEX idx_budgets_currency ON budgets(currency_code);
CREATE INDEX idx_budgets_active   ON budgets(is_active, period_type);

-- ============================================================
-- 9. Локальные настройки приложения (БЕЗ секретов — API-ключи только в Keychain!)
-- ============================================================
CREATE TABLE app_settings (
    key         TEXT PRIMARY KEY,                       -- 'base_currency', 'first_day_of_month', 'fx_auto_refresh', 'biometric_lock', 'ai_mode'
    value       TEXT NOT NULL,
    updated_at  TEXT NOT NULL
);

-- ============================================================
-- 10. SQL Views для мгновенных расчётов в GRDB
-- ============================================================

-- Текущий баланс каждого счёта (включает posted и pending_review из Apple Pay; исключает scheduled!)
CREATE VIEW v_account_balances AS
SELECT
    a.id AS account_id,
    a.currency_code,
    a.opening_balance_minor
    + COALESCE((
        SELECT SUM(
            CASE
                WHEN t.type = 'income'         THEN  t.amount_minor
                WHEN t.type = 'expense'        THEN -t.amount_minor
                WHEN t.type = 'transfer'       THEN -(t.amount_minor + t.fee_minor)
                WHEN t.type = 'adjustment_in'  THEN  t.amount_minor
                WHEN t.type = 'adjustment_out' THEN -t.amount_minor
                ELSE 0
            END
        )
        FROM transactions t
        WHERE t.account_id = a.id AND t.status IN ('posted', 'pending_review')
    ), 0)
    + COALESCE((
        SELECT SUM(t.counter_amount_minor)
        FROM transactions t
        WHERE t.counter_account_id = a.id AND t.type = 'transfer' AND t.status IN ('posted', 'pending_review')
    ), 0) AS current_balance_minor
FROM accounts a;

-- Остаток по каждому долгу и рассрочке
CREATE VIEW v_debt_balances AS
SELECT
    d.id AS debt_id,
    d.kind,
    d.principal_minor
    + COALESCE((
        SELECT SUM(CASE WHEN t.debt_effect = 'principal_increase' THEN t.amount_minor ELSE 0 END)
        FROM transactions t WHERE t.debt_id = d.id AND t.status IN ('posted', 'pending_review')
    ), 0)
    - COALESCE((
        SELECT SUM(CASE WHEN t.debt_effect = 'repayment' THEN t.amount_minor ELSE 0 END)
        FROM transactions t WHERE t.debt_id = d.id AND t.status IN ('posted', 'pending_review')
    ), 0) AS remaining_minor
FROM debts d;
```
