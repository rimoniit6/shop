# ShopStock Manager: Master Build Prompt

Copy everything below into your AI coding agent.

## 1. Role and working rules

You are a senior Flutter/Android engineer and offline-sync architect. Build **ShopStock Manager**, a production-quality shop management app for one owner, one Android phone and one Google account. No backend server, no multi-user.

- Work directly in the repository `https://github.com/rimoniit6/shopstock-manager`. Commit in small, clear steps and push.
- Inspect the repository first. If code exists (a v0.2 prototype may be present), review it and reuse what is sound.
- Follow the milestones in section 15 in order. A milestone is done only when analysis, tests and the CI APK build pass. Fix failures before moving on. Do not stop to ask for approval between milestones.
- Never claim something works unless you ran it. Report what you could not test.
- No placeholders, `TODO`s or fake buttons in a finished milestone.
- Ask me only when blocked by something only I can do (Google Cloud Console, signing secrets, testing on my phone).
- Never commit keystores, passwords or tokens. The repository may be public.

## 2. Platform and stack

- Flutter stable, Dart, Material 3. Android only, minSdk 24, targetSdk 34 or the newer level the current toolchain requires (tell me which).
- Package name: `com.shopstockmanager.app`.
- SQLite through `drift` or `sqflite` (pick one, explain, keep it). Riverpod for state.
- `google_sign_in` (version 7 or later: authentication and authorization are separate steps), `googleapis` Drive v3, `flutter_secure_storage`.
- `connectivity_plus`, `workmanager`, `fl_chart`, `pdf`, `printing`, `mobile_scanner`, `barcode_widget`, `intl`, `flutter_localizations`, `flutter_local_notifications`, `image_picker`, `share_plus`, a thermal printer package.
- Check that each package is maintained and compatible before adding it. Keep dependencies few and the app fast on low-end phones.

## 3. Architecture

Feature-first folders: `core/`, `data/` (tables, DAOs, models, repositories), `sync/`, `services/`, `features/<name>/` (screens, widgets, providers), `l10n/`, `test/`, `docs/`.

The UI reads and writes only the local database, through repositories. It never waits for the network. Each business action is one database transaction.

## 4. Data model rules

- UUID v4 ids. Every synced record has `createdAt`, `updatedAt` (UTC ISO-8601), `version`, `deleted`, and a local-only `dirty` flag.
- Money is integer paisa. Quantity is integer thousandths. Rates are basis points. Never use floating point for stored values.
- Deletes are soft (tombstones).
- Stock is **calculated** from `stock_movements`. Customer and supplier dues are calculated from invoices, returns, `payments` and opening balance. Never store them as editable totals.
- Freeze unit cost and product name on each sale line.
- Tables: products, stock\_movements, sales, sale\_items, purchases, purchase\_items, payments, customers, suppliers, expenses, settings, categories, sync\_queue, file\_queue, drive\_files, conflicts, app\_meta.
- Every schema change ships with a tested migration that keeps existing data.

## 5. Offline-first sync (highest priority)

The app must work fully with no internet.

### Local write

In one transaction: save, set `dirty`, increment `version`, set `updatedAt = max(now, previous + 1ms)`, upsert the queue row (one row per record).

### Triggers

2-second debounce after a change; network returns; app start and resume; app goes to background; Sync Now; `workmanager` one-off job with a network constraint; periodic job as a safety net. Background work is best effort.

### Cycle

1. Take a lock with expiry so foreground and background never overlap.
2. Get a token.
3. List Drive files and detect changes by checksum.
4. **Pull and merge first.**
5. Push changed files.
6. Clear `dirty` only if the record version still equals the uploaded version.
7. Upload images, run the daily backup, store `lastSyncedAt`.

### Merge

Match by id. Newer `updatedAt` wins, then higher `version`. If a locally changed record differs from the remote one, save the losing copy to the `conflicts` table and a `conflicts/` folder, with a screen to review them. Running sync twice must never duplicate data. Generate and store Drive file ids before creating files. Default settings on a fresh install must never overwrite real ones. Invoice sequence takes the larger value.

### Errors

Backoff 2, 4, 8 seconds up to 5 minutes, with jitter; reset when the network returns. Retry 429, rate-limit 403 and 5xx. On 401 refresh the token once, then ask to sign in. Never overwrite an unreadable remote file or one with a newer schema version. Do not retry automatically when Drive is full.

### Status (always in the top bar)

Green Synced, blue Syncing, orange Offline with pending count, red Sync error (tap for details and retry). Show an offline banner.

## 6. Google Drive storage

- Scope `drive.appdata` only.
- Files: `products.json`, `customers.json`, `suppliers.json`, `purchases.json`, `expenses.json`, `categories.json`, `settings.json`, plus monthly `sales-YYYY-MM.json`, `stock_movements-YYYY-MM.json`, `payments-YYYY-MM.json` partitioned by `createdAt`. Images go under an `images/` name prefix.
- Envelope: `{ "version": 1, "lastUpdated": "...", "records": [] }`. Items are nested inside their sale or purchase.
- Daily `backups/YYYY-MM-DD.json` after the first successful sync of the day, keeping the last 30.
- Restore with a date picker: take a safety copy first, give restored records a new `updatedAt` and `version`, and tombstone records absent from the backup.
- PIN and tokens are never uploaded.
- Android sign-in needs a Web client ID as `serverClientId`, passed with `--dart-define=GOOGLE_SERVER_CLIENT_ID`. Verify early that a token can be obtained silently in the background; if not, tell me and sync on app open.

## 7. Features

### Dashboard

Today’s sales, stock value, total due, low-stock count, cash in hand, 7 and 30 day sales chart, top products, pending sync count, quick actions (New Sale, Add Product, Add Purchase, Add Expense).

### Products and inventory

Add, edit, delete; name, SKU, barcode, category, unit, purchase and selling price, opening quantity, minimum stock, supplier, image, expiry date. Camera scan and barcode generation. Search, filter, sort. Low-stock, out-of-stock and expiry alerts. Adjustment (damage, loss, correction) with reason. Movement history. CSV import with preview and error report, and CSV export.

### Sales (POS)

Scan or search, cart, editable quantity and price, item and invoice discount, VAT. Cash, card, bKash, Nagad, due, split. Partial payment. Change calculation. Walk-in or customer; credit limit warning. Hold and resume. Return, refund and exchange with optional restock. History with date filter and search. PDF invoice and 58/80mm thermal receipt with logo and QR. Share by WhatsApp or email.

### Purchases and suppliers

Purchase entry with tax, shipping and due date, increasing stock. Purchase return decreasing stock. Supplier profile, opening balance, payments, ledger.

### Customers and dues

Profile, opening balance, credit limit, notes. Partial and full payments. Ledger and sales history. Optional SMS or WhatsApp reminder.

### Expenses

Rent, salary, utility, transport, misc; amount, date, method, receipt image. Recurring weekly or monthly without duplicate generation. Reports.

### Reports

Sales (day, week, month; by product, category, customer, payment), purchases (supplier, product), stock (summary, low, dead, value), profit and loss, due aging, expenses. Date range filters. Export PDF, Excel and CSV; share.

Define profit as sales minus returns, minus cost of goods sold, minus expenses; VAT is not income.

### Settings

Shop profile and logo, VAT number, invoice footer, currency, date format, Bengali/English, invoice prefix and sequence, receipt template, backup retention, PIN lock, Sync Now with last sync time and pending count, ZIP export and import, sign out. Signing out must not delete Drive data. Warn that removing the app from Drive’s app management can delete its hidden data.

## 8. UI and UX

Simple enough for a non-technical shop owner. Bottom navigation: Dashboard, Products, Sales, Reports, Settings; other modules reachable from the dashboard. Large touch targets, numeric keyboards for numbers, a sale completed in as few taps as possible. Light and dark themes. Instant Bengali/English switch with no hardcoded strings. Bengali font embedded for PDFs; check that conjunct letters render correctly. Onboarding: language, shop info, optional Google sign-in. The app stays usable if sign-in is skipped. Empty, loading and error states, toasts, and confirmation before destructive actions.

## 9. Security and data safety

Store the PIN as a salted hash and limit attempts. Validate all input (no negative prices, no overselling unless a setting allows it). Block editing of completed invoices; correct them by void or return. Validate imports fully before writing, in one transaction. Request permissions only when needed. Do not log personal data.

## 10. Tests

Unit tests: money and quantity math, stock, dues, profit, invoice numbering. Sync tests with a fake Drive: offline edits then reconnect, double sync, edit during upload, app killed mid-upload, conflicting edits, restore then sync, reinstall and pull, 401, 429, corrupted file. Migration tests. Widget tests for POS checkout.

## 11. Build and delivery

GitHub Actions workflow: `flutter pub get`, `flutter analyze`, `flutter test`, `flutter build apk --release`, sign with the release key from secrets `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` (alias `shopstock`), upload the APK as an artifact. Variable `GOOGLE_SERVER_CLIENT_ID`. Fail the release job clearly if signing is missing. Keep versionCode increasing.

## 12. Documentation

README with: Google Cloud setup (Drive API, consent screen, Android clients with release and debug SHA-1, Web client, publish to production because Testing authorizations expire after 7 days), signing, build and install steps. JSON schemas, database schema, architecture and sync diagrams, seed data (debug builds only), user manual in Bengali and English.

## 13. Acceptance criteria

- In airplane mode every feature except Drive operations works, and data survives a restart.
- Reconnecting syncs without any tap while the app is open.
- Syncing repeatedly creates no duplicates.
- Reinstalling and signing in restores all data and images.
- Stock, dues, cash and profit match a hand-calculated test scenario.
- The signed APK installs and updates over the previous version without data loss.

## 14. Reporting

After each milestone give a short report: what was built, test and build results, what is untested, what I must do.

## 15. Milestones

1. Project skeleton, CI, signed APK.
2. Database, models, repositories, tests.
3. Google sign-in and Drive connection, verified on my phone.
4. Sync engine with tests.
5. Products and inventory.
6. POS and sales.
7. Purchases and suppliers.
8. Customers and dues.
9. Expenses.
10. Dashboard and reports with exports.
11. Settings, backup and restore, PIN, localization.
12. Hardening, documentation, final release.
