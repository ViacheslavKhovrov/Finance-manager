# FinanceManager (Android)

**FinanceManager** is a 100% free, local-first, privacy-first personal finance application for Android tailored for Kazakhstan banks (**Kaspi Bank**, **Freedom Bank**, **Halyk Bank**) and Cash, with complete **EN + RU** localization.

## Product & Privacy Principles
- **Local-First & Zero Accounts:** All financial data stays on-device in SQLite (WAL mode). No accounts, subscriptions, ads, or analytics telemetry.
- **No `READ_SMS` Permission:** Bank activity is captured strictly via optional, user-enabled local `NotificationListenerService` (Kaspi, Freedom, Halyk, Google Pay), on-device PDF/CSV statement import, or on-device ML Kit receipt OCR.
- **Exact Money Math:** All monetary values are stored as `Long` minor units and calculated with `BigDecimal` (`RoundingMode.HALF_EVEN`); FX rates are stored as `rateMicros: Long` (`1_000_000L` scale). Floating-point types (`Double`/`Float`) are never used for currency amounts or rates.
- **Single-Writer Widget:** The Jetpack Glance Home Screen widget never opens Room or SQLite. The app atomically writes `filesDir/widget-snapshot.json`, and the widget reads only that snapshot.

## Architecture
The project is structured into two Gradle modules:

- **`:core`** (Android Library — pure domain, database, parsers, analytics, AI):
  - `domain/`: `Money`, `CurrencyCode`, `MoneyFormatting`, `DateFormatting` (custom financial month start day 1–28), immutable models.
  - `persistence/`: Room SQLite database (`WAL`, `PRAGMA foreign_keys = ON`, `OnConflictStrategy.ABORT` / `@Upsert`), FTS4 full-text search (`transactions_fts`), SQL Views (`v_account_balances`, `v_debt_balances`), `SeedData`, `DemoDataSeeder` (Kazakhstan portfolio), `WidgetSnapshotStore`, `SharedImportInbox`.
  - `services/`: `FxConverter`, `FxRateSyncService` (NBK XML + Frankfurter JSON with 24h cache), `AccountService` (dual-mode manual balance edit), `TransactionService` (splits invariant & FTS4), `AnalyticsService`, `InstallmentPlanner` (Kaspi Red / 0-0-12), `DebtService`, `RecurringService`, `BudgetService` (rollover + pace).
  - `automation/`: `RuleEngine` (NFC Cyrillic normalization + KZ brand dictionary) & `Deduplicator` (SHA-256 `import_hash` + ±3-day fuzzy reconciliation).
  - `importexport/`: On-device `PDFBox-Android` parsers (`KaspiPdfParser`, `FreedomPdfParser`, `HalykPdfParser`), `UniversalCsvImporter` (UTF-8 / Windows-1251 auto-detection + interactive column mapper), `ReceiptTextParser`, `BackupService` (`.sqlite` via `VACUUM INTO`, `.json` with optional **AES-256-GCM + PBKDF2** encryption, `.csv` with UTF-8 BOM & formula neutralization), `ImportExecutionService` (1-tap rollback).
  - `ai/`: 3-tier `FinanceAiProvider` — Tier 1 `DeterministicFinanceAiProvider` (offline RU+EN with inline mini-charts), Tier 2 on-device smart model wrapper, Tier 3 optional BYOK `ByokCloudAiProvider` (Claude / OpenAI / Gemini) gated behind `PrivacyScrubber` (aggregate-only prompt with PII stripping).
- **`:app`** (Jetpack Compose + Material 3 UI):
  - 4-tab `NavigationBar`: `Overview`, `Activity` (List + Calendar + FTS4), `Insights` (Reports with native Canvas Donut/Bar/Line charts + Budgets), `Accounts` (Debit/Cash, Credit Cards, Debts & Installments, Subscriptions).
  - Top bar actions: `+` Quick Add (calculator keypad + multi-currency transfer + ML Kit receipt OCR + Splits) and `✨ AI` Finance Assistant chat.
  - `security/`: `KeystoreSecretStore` (Android Keystore AES-256-GCM — BYOK keys are never written to SQLite or plain SharedPreferences) & `BiometricLockManager` (`BiometricPrompt` + `FLAG_SECURE`).
  - `notifications/`: `PaymentNotificationListenerService` & `NotificationScheduler` (WorkManager budget 80%/100% and credit card/bill reminders).
  - `widget/`: `NetWorthGlanceWidget` (Jetpack Glance, Single-Writer JSON reader).

## Build & Test Commands

```bash
# Run all unit and Robolectric tests across :core and :app
./gradlew testDebugUnitTest

# Build Debug APK and run Android Lint
./gradlew assembleDebug lintDebug
```

## Security Notes
- **Android Keystore:** Optional cloud AI API keys are encrypted with hardware-backed AES-256-GCM keys in `AndroidKeyStore` (`KeystoreSecretStore`).
- **Screen Privacy & Biometrics:** `FLAG_SECURE` is applied when the app backgrounds and whenever Biometric Lock is enabled.
- **PII Scrubbing:** Optional cloud AI requests only transmit anonymized category aggregates after `PrivacyScrubber` strips card numbers, 12-digit IIN/BIN, IBANs, phone numbers, and emails.
- **Backup Security:** Encrypted JSON exports use `PBKDF2WithHmacSHA256` (120,000 iterations) + `AES/GCM/NoPadding` (256-bit key, random salt & IV).
- **Path & Formula Safety:** Shared `ACTION_SEND` files are staged inside a confined directory with canonical path checks; CSV exports neutralize spreadsheet formula injection (`=`, `+`, `-`, `@`).
