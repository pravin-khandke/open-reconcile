# open-reconcile Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a self-hosted bank reconciliation web app that imports bank and invoice data, proposes payment-to-invoice matches, lets a person confirm them, and exports approved allocations for an ERP.

**Architecture:** Spring Boot REST API with PostgreSQL, a separate React front end, and background jobs for import, OCR and matching. Files arrive through the UI or an `inbound` folder and feed one import pipeline. Matching runs in layers (exact keys, trigram candidates, fuzzy scoring, combination search) and every proposal waits for human approval.

**Tech Stack:** Java, Spring Boot 3.3.x, PostgreSQL 17 (`pg_trgm`, `fuzzystrmatch`), Flyway, Tesseract via tess4j, Apache PDFBox, Apache POI, React 18 with Vite, Docker Compose. Versions are set by the upgrade plan, never newer than the commit date.

**Spec:** `docs/design.md`

## Global Constraints

- Single company per installation. Local login with roles admin and reviewer.
- Use only libraries and versions available on each commit's date.
- History is simulated, starting 1 October 2024. Upgrades are their own commits, dated after the real release, with build and tests passing.
- Release dates are verified from package registries, not memory.
- Commit rules from `CLAUDE.md`: no more than 5 commits per day, random count per active day, mostly Saturdays, Sundays, or after 7 PM on weekdays, frequent small commits, dates never go backwards.
- `CLAUDE.md` is never committed. No `Co-Authored-By` or any Claude or Anthropic attribution anywhere.
- All documentation lives in `docs/`.
- Nothing is exported until a human approves it. No auto-approval.
- Currencies INR and USD, one currency per payment, no conversion. Money uses exact decimals.
- Export unit is one row per payment-to-invoice allocation.
- Scale target: 50,000 open invoices and 5,000 payments a month.
- No paid or cloud services. OCR is self-hosted.
- Every file format is handled by a plugin through the same interface, including the built-in NACHA and tabular ones. Plugins are jars in `plugins/`, load at startup, and cannot skip human approval.
- Worldwide use: admins enable any ISO 4217 currency, still no conversion.
- Open-source friendly licenses only.

## Review Focus

1. A statement file with a BOM, semicolon delimiter, or Indian number grouping such as `1,25,000.50` imports with correct amounts, not zero or an error.
2. The same file dropped twice, or two files containing the same UTR, never creates duplicate payments.
3. NACH or ACH returns and reversals (negative or return-coded entries) are never proposed as payments against invoices.
4. A payment with no plausible invoice shows as unmatched with no forced guess. A fully paid invoice is never proposed again.
5. Combination search on 50,000 open invoices stays within its size cap and time limit and returns a result instead of hanging.

---

## File Structure

```
backend/                      Spring Boot (Maven)
  src/main/java/com/openreconcile/
    auth/        users, roles, login
    admin/       settings, audit log
    profile/     input and output profiles
    ingest/      parsers (tabular, nacha, ocr), pipeline, folder watcher
    domain/      entities and repositories
    matching/    candidate search, scoring, combination engine
    review/      queue, link and unlink, approve, reopen
    export/      allocation rows, csv and xls writers
  src/main/resources/db/migration/   Flyway SQL
  src/test/java/...                  tests mirror main
frontend/                     React and Vite
sample-data/                  US and Indian sample files used as test data
plugin-api/                   plugin interface module
plugins/bofa-ach/             Bank of America ACH example plugin
inbound/  outbound/  plugins/ mounted folders (.gitkeep only)
docs/                         design.md, build-plan.md, upgrade-plan.md
tools/                        commit date scheduling helpers
docker-compose.yml
```

---

### Task 1: Upgrade plan and commit scheduling

**Files:**
- Create: `docs/upgrade-plan.md`, `tools/commit_schedule.py`, `tools/commit.sh`, `tools/test_commit_schedule.py`

**Interfaces:**
- Produces: `generate_schedule(start: date, end: date, seed: int) -> list[datetime]` and `tools/commit.sh "<message>"`, which commits with `GIT_AUTHOR_DATE` and `GIT_COMMITTER_DATE` set to the next unused schedule entry. The schedule is stored in `.commit-schedule.json`, which is listed in `.git/info/exclude`.

- [ ] **Step 1: Write failing tests** in `tools/test_commit_schedule.py`:
  - `test_no_day_exceeds_five_commits`: every date has 1 to 5 entries.
  - `test_weekday_commits_are_after_7pm`: weekday entries have hour >= 19.
  - `test_weekends_dominate`: over 6 months, more than 50% of entries fall on Saturday or Sunday.
  - `test_dates_never_go_backwards`: list is sorted ascending.
  - `test_first_commit_is_2024_10_01`: first entry date is 2024-10-01.
- [ ] **Step 2: Run** `/usr/bin/python3 -m unittest tools/test_commit_schedule.py`. Expected: FAIL, module missing.
- [ ] **Step 3: Implement `generate_schedule`** in `tools/commit_schedule.py` with seeded `random`. Not every day is active. 1 Oct 2024 is a Tuesday, so it is forced active with entries after 19:00.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Write `docs/upgrade-plan.md`.** For each dependency in the tech stack, look up real release dates from the registries (Maven Central, npm, PostgreSQL and Docker image tags). Record a table of version, release date, planned adoption date, and the task that makes the upgrade commit. Pin only versions released on or before 1 Oct 2024 for the baseline.
- [ ] **Step 6: Commit** with `tools/commit.sh "docs: add upgrade plan and commit scheduling"`. Every later "Commit" step uses `tools/commit.sh` the same way.

### Task 2: Backend skeleton and Compose

**Files:**
- Create: `backend/pom.xml`, `backend/src/main/java/com/openreconcile/OpenReconcileApplication.java`, `backend/src/test/java/com/openreconcile/HealthTest.java`, `docker-compose.yml`, `README.md`

**Interfaces:**
- Produces: `GET /api/health` returns `{"status":"UP"}`. Docker Compose service `db` (PostgreSQL 17) with `pg_trgm` and `fuzzystrmatch` extensions enabled by migration V1.

- [ ] **Step 1: Write failing test** `health_returns_up` using `@SpringBootTest` and Testcontainers PostgreSQL, asserting status 200 and body `{"status":"UP"}`.
- [ ] **Step 2: Run** `mvn -q test -Dtest=HealthTest`. Expected: FAIL.
- [ ] **Step 3: Create the Spring Boot app, Flyway, and V1 migration** enabling `pg_trgm` and `fuzzystrmatch`. Versions come from the upgrade plan baseline.
- [ ] **Step 4: Run test.** Expected: PASS.
- [ ] **Step 5: Add `docker-compose.yml`** with `db`, `backend` and mounted `./inbound` and `./outbound`, and a README with the one-command start.
- [ ] **Step 6: Commit.**

### Task 3: Domain schema

**Files:**
- Create: `backend/src/main/resources/db/migration/V2__domain.sql`, entities and repositories under `domain/`
- Test: `domain/SchemaTest.java`

**Interfaces:**
- Produces entities: `Customer(id, externalRef, name)`, `Invoice(id, customerId, number, amount, currency, issueDate, dueDate, remaining)`, `Payment(id, source{ACH,CHECK_OCR,STATEMENT}, amount, currency, date, reference, utr, chequeNo, narration, payer, status{NEW,PROPOSED,APPROVED,EXPORTED,UNMATCHED}, importFileId)`, `Allocation(id, paymentId, invoiceId, amount, status)`, `ImportFile(id, name, sha256, kind, status)`, `AuditLog(id, userName, action, entity, entityId, at, detail)`. Money columns are `NUMERIC(19,4)`. Unique index on `ImportFile.sha256`. Trigram GIN indexes on `Customer.name`, `Payment.payer`, `Invoice.number`. GIN `tsvector` index on `Payment.narration`.

- [ ] **Step 1: Write failing tests** in `SchemaTest`: `money_keeps_four_decimals` (save `1250.5000`, read back equal), `duplicate_file_hash_rejected`, `trigram_index_exists_on_customer_name`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Write V2 migration and entities** as specified above.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 4: Authentication and users

**Files:**
- Create: `auth/User.java`, `auth/UserService.java`, `auth/SecurityConfig.java`, `auth/BootstrapAdmin.java`
- Test: `auth/AuthTest.java`

**Interfaces:**
- Produces: roles `ADMIN`, `REVIEWER`. `UserService.create(String username, String password, Role role) -> User`. Passwords hashed with BCrypt. Environment variables `ADMIN_USERNAME` and `ADMIN_PASSWORD` create the first admin when no users exist. `/api/admin/**` requires `ADMIN`. All other `/api/**` except health and login requires login.

- [ ] **Step 1: Write failing tests:** `bootstrap_creates_admin_from_env_when_empty`, `bootstrap_does_nothing_when_users_exist`, `reviewer_gets_403_on_admin_api`, `anonymous_gets_401`, `password_is_not_stored_in_plain_text`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement** with Spring Security session login (form or JSON login endpoint `POST /api/login`).
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 5: Admin settings and audit log

**Files:**
- Create: `admin/SettingsService.java`, `admin/SettingsController.java`, `admin/AuditService.java`, migration `V3__settings.sql`
- Test: `admin/SettingsTest.java`

**Interfaces:**
- Produces: `SettingsService.get(SettingKey key) -> String` with defaults when unset, `set(SettingKey key, String value, String userName)`. Keys and defaults: `AMOUNT_TOLERANCE=0.00`, `DATE_WINDOW_DAYS=30`, `MAX_SPLIT_INVOICES=6`, `CONFIDENCE_HIGH=0.90`, `CONFIDENCE_LOW=0.60`, `ENABLED_CURRENCIES=INR,USD` (any ISO 4217 code accepted), `DEFAULT_CURRENCY=INR`, `INBOUND_PATH=/data/inbound`, `OUTBOUND_PATH=/data/outbound`, `PLUGIN_PATH=/data/plugins`, `INBOUND_POLL_SECONDS=30`, `OCR_LANGUAGE=eng`, `OCR_LOW_CONFIDENCE=0.70`, `RETENTION_DAYS=365`. `GET/PUT /api/admin/settings`. Every `set` writes an `AuditLog` row.

- [ ] **Step 1: Write failing tests:** `defaults_returned_when_unset`, `set_persists_and_audits_user_and_time`, `invalid_tolerance_rejected` (negative or non-numeric), `reviewer_cannot_change_settings`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement** with per-key validation in `SettingKey`.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 6: Input profiles and tabular importer

**Files:**
- Create: `profile/InputProfile.java`, `profile/InputProfileService.java`, `ingest/TabularParser.java`, `ingest/NumberDateParsing.java`, migration `V4__profiles.sql`
- Test: `ingest/TabularParserTest.java`; sample files in `sample-data/`

**Interfaces:**
- Produces: `InputProfile(id, name, kind{CUSTOMERS,INVOICES,BANK_STATEMENT}, format{CSV,XLS,XLSX}, delimiter, hasHeader, dateFormat, columnMap: Map<CanonicalField,String>)`. `TabularParser.parse(InputStream in, InputProfile p) -> List<Map<CanonicalField,String>>`. `NumberDateParsing.parseAmount(String s) -> BigDecimal` and `parseDate(String s, String format) -> LocalDate`. Canonical fields: `CUSTOMER_REF, CUSTOMER_NAME, INVOICE_NO, AMOUNT, CURRENCY, DATE, DUE_DATE, UTR, CHEQUE_NO, NARRATION, PAYER`.

- [ ] **Step 1: Write failing tests:** `parseAmount("1,25,000.50")` equals `125000.50`, `parseAmount("1,250.50")` equals `1250.50`, `parseAmount("(500.00)")` equals `-500.00`, `parseDate("28/09/2025","dd/MM/yyyy")` equals 2025-09-28, `csv_with_bom_and_semicolon_parses`, `xlsx_and_xls_parse_same_rows`, `missing_mapped_column_gives_clear_error`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement parsers** using Apache POI for XLS/XLSX and a CSV library. Strip BOM. Sample files include one US and one Indian bank statement layout.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 7: NACHA parser

**Files:**
- Create: `ingest/NachaParser.java`, `ingest/NachaEntry.java`
- Test: `ingest/NachaParserTest.java`; `sample-data/sample.ach`

**Interfaces:**
- Produces: `NachaParser.parse(InputStream in) -> List<NachaEntry>`, `NachaEntry(transactionCode, amount: BigDecimal, individualName, individualId, traceNumber, effectiveDate: LocalDate, isReturn: boolean)`. Amount is parsed from cents. Return entries (addenda type 99 or return transaction codes) have `isReturn=true`.

- [ ] **Step 1: Write failing tests:** `parses_94_char_records`, `amount_in_cents_becomes_decimal` (`0000125000` gives `1250.00`), `return_entry_flagged`, `bad_record_length_gives_error_with_line_number`, `batch_and_file_control_totals_verified`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement** fixed-width parsing by record type 1, 5, 6, 7, 8, 9.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 7A: File-type plugin interface and registry

**Files:**
- Create: `plugin-api/` (separate small Maven module published as `open-reconcile-plugin-api`), `ingest/plugin/ParserRegistry.java`, `ingest/plugin/PluginLoader.java`, `ingest/plugin/NachaPlugin.java`, `ingest/plugin/TabularPlugin.java`, `docs/plugins.md`
- Test: `ingest/plugin/PluginLoaderTest.java`; a tiny test plugin jar built in the test

**Interfaces:**
- Produces in `plugin-api`: `interface FileTypePlugin { String id(); String name(); String version(); boolean supports(FileSample sample); ParseResult parse(InputStream in, ParseContext ctx) throws ParseException; }`, `FileSample(String filename, byte[] firstBytes)`, `ParseResult(List<PaymentRecord> payments, List<InvoiceRecord> invoices, List<CustomerRecord> customers, List<String> warnings)`, `ParseContext(Map<String,String> options)`. Records carry the canonical fields from Task 6 and an `isReturn` flag. Plugins are discovered with `ServiceLoader` from jars in `PLUGIN_PATH` (default `/data/plugins`), each in its own class loader.
- Produces: `ParserRegistry.pick(FileSample) -> Optional<FileTypePlugin>` (first enabled plugin whose `supports` is true, ties broken by plugin id), `ParserRegistry.list() -> List<PluginInfo(id, name, version, enabled, loadError)>`, `setEnabled(String id, boolean enabled)`. A jar that fails to load appears in `list()` with `loadError` and never stops startup. `NachaPlugin` and `TabularPlugin` wrap the parsers from Tasks 6 and 7 and are registered as built-ins. Plugins can only return records. They have no database or approval access.

- [ ] **Step 1: Write failing tests:** `loads_test_plugin_jar_from_folder`, `broken_jar_listed_with_error_and_app_still_starts`, `registry_picks_plugin_by_supports`, `disabled_plugin_is_not_picked`, `nacha_and_tabular_are_registered_as_builtin_plugins`, `plugin_returned_return_entry_is_flagged`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement** the API module, loader, registry and built-in wrappers. Write `docs/plugins.md` showing how to build a plugin jar against `plugin-api`.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 7B: Bank of America ACH plugin (worked example)

**Files:**
- Create: `plugins/bofa-ach/` (its own Maven module producing `bofa-ach-plugin.jar`), `sample-data/bofa/`
- Test: `plugins/bofa-ach/src/test/java/BofaAchPluginTest.java`

**Interfaces:**
- Consumes: `FileTypePlugin` and `NachaParser` from Tasks 7 and 7A.
- Produces: `BofaAchPlugin` registered through `META-INF/services`. `supports` recognizes Bank of America files by the immediate origin name in the NACHA file header, or by filename pattern if the sample requires it.

- [ ] **Step 1: Obtain a real Bank of America ACH sample file or published layout from the project owner. Do not invent the layout.** If none is available, stop here and ask.
- [ ] **Step 2: Write failing tests** against the sample: `supports_bofa_file_header`, `rejects_other_bank_file`, `parses_sample_entries_to_payment_records`, `bofa_specific_fields_land_in_narration`.
- [ ] **Step 3: Implement** by reusing `NachaParser` and adding only the Bank of America specifics.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 8: Import pipeline, jobs, and inbound folder

**Files:**
- Create: `ingest/ImportService.java`, `ingest/ImportController.java`, `ingest/InboundFolderWatcher.java`, `ingest/JobRunner.java`
- Test: `ingest/ImportServiceTest.java`, `ingest/InboundFolderWatcherTest.java`

**Interfaces:**
- Consumes: `ParserRegistry` (Task 7A, replaces direct use of the parsers), `SettingsService`, `ImportFile` entity. A file no enabled plugin supports gets status `FAILED` with message `no plugin supports this file`.
- Produces: `ImportService.submit(String filename, byte[] content, Optional<Long> inputProfileId) -> ImportFile` (computes SHA-256, rejects known hashes with status `DUPLICATE`, queues a job). `POST /api/imports` (multipart). `JobRunner` runs queued imports in a background executor and updates `ImportFile.status` through `QUEUED, RUNNING, DONE, FAILED, DUPLICATE`. Rows with the same `utr` or `(chequeNo, amount, date)` as an existing payment are skipped. Return entries are stored as `UNMATCHED` payments with a return flag and never proposed. The watcher polls `INBOUND_PATH` every `INBOUND_POLL_SECONDS` and moves processed files to `processed/` and failed ones to `failed/`. A daily `RetentionJob.purge()` deletes stored uploads and check images older than `RETENTION_DAYS`, keeping payment and audit rows.

- [ ] **Step 1: Write failing tests:** `retention_job_deletes_old_files_but_keeps_payments`, `same_file_twice_second_is_duplicate`, `same_utr_in_two_files_creates_one_payment`, `ach_return_entry_not_proposable`, `watcher_picks_up_file_and_moves_to_processed`, `watcher_moves_bad_file_to_failed`, `upload_returns_immediately_with_queued_status`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement** the service, executor, watcher and controller.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 9: OCR for checks and invoices

**Files:**
- Create: `ingest/ocr/OcrService.java`, `ingest/ocr/CheckExtractor.java`, `ingest/ocr/OcrResult.java`
- Test: `ingest/ocr/CheckExtractorTest.java`; sample check images in `sample-data/checks/`

**Interfaces:**
- Produces: `OcrService.recognize(byte[] imageOrPdfPage) -> OcrResult(text, wordConfidence)`. PDFs are split into one image per page (PDFBox). `CheckExtractor.extract(OcrResult r) -> CheckFields(payer, amount, date, chequeNo, micr, fieldConfidence: Map<String,Double>)`. Fields under `OCR_LOW_CONFIDENCE` are flagged. Checks create `Payment(source=CHECK_OCR)`, one per page.

- [ ] **Step 1: Write failing tests:** `extracts_amount_and_check_number_from_sample`, `multi_page_pdf_gives_one_payment_per_page`, `low_confidence_field_is_flagged`, `unreadable_page_creates_payment_needing_manual_entry` (no exception, status `NEW`, empty fields flagged), `indian_cheque_9_digit_micr_extracted`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement** with tess4j and PDFBox. Preprocess with grayscale and threshold.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 10: Candidate search and scoring

**Files:**
- Create: `matching/CandidateFinder.java`, `matching/Scorer.java`, `matching/JaroWinkler.java`
- Test: `matching/CandidateFinderTest.java`, `matching/ScorerTest.java`

**Interfaces:**
- Produces: `CandidateFinder.invoicesFor(Payment p) -> List<ScoredInvoice>` using, in order: exact `UTR`, `chequeNo`, invoice number found in narration, then date window (`DATE_WINDOW_DAYS`) and customer ID filters, then `pg_trgm` similarity (`%` operator, threshold 0.3) on payer vs customer name, then Levenshtein on invoice numbers, then `tsvector` search on narration. `Scorer.score(Payment, Invoice) -> double` in 0..1, combining name Jaro-Winkler, amount closeness and key matches. Only invoices with `remaining > 0` are considered.

- [ ] **Step 1: Write failing tests:** `jaro_winkler_scott_vs_skott_above_0_8`, `reordered_name_scores_high`, `exact_utr_in_narration_wins_over_fuzzy`, `fully_paid_invoice_never_returned`, `typo_in_invoice_number_found_by_levenshtein`, `no_candidates_returns_empty_list`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement** with native SQL for trigram and full-text, Java for Jaro-Winkler.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 11: Combination engine and match classification

**Files:**
- Create: `matching/CombinationFinder.java`, `matching/MatchClassifier.java`, `matching/MatchProposal.java`, `matching/MatchingJob.java`
- Test: `matching/CombinationFinderTest.java`, `matching/MatchClassifierTest.java`, `matching/MatchingPerformanceTest.java`

**Interfaces:**
- Consumes: `CandidateFinder`, `SettingsService`.
- Produces: `CombinationFinder.find(BigDecimal amount, List<Invoice> candidates, int maxSize, Duration limit) -> List<List<Invoice>>`. `MatchClassifier.classify(Payment, List<Invoice>) -> MatchCase{EXACT, OVERPAYMENT, UNDERPAYMENT, SPLIT, MULTI_PAYMENT, UNMATCHED}` with the difference amount. `MatchProposal(paymentId, allocations, matchCase, difference, confidence)`. Proposals are stored with payment status `PROPOSED` and never auto-approved. Exact means the difference is within `AMOUNT_TOLERANCE`.

- [ ] **Step 1: Write failing tests:** `one_payment_equals_one_invoice_is_exact`, `payment_larger_than_invoice_is_overpayment_with_excess`, `payment_smaller_is_underpayment_with_shortfall`, `payment_equals_sum_of_three_invoices_is_split`, `two_payments_sum_to_one_invoice_is_multi_payment`, `combination_size_capped_at_max_split_invoices`, `combination_search_stops_at_time_limit_and_returns_partial` and `performance_50000_invoices_under_2_seconds_per_payment`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement** a bounded subset-sum search over candidates pruned by customer and amount. Use integer minor units to avoid rounding.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 12: Review API

**Files:**
- Create: `review/ReviewController.java`, `review/ReviewService.java`
- Test: `review/ReviewServiceTest.java`

**Interfaces:**
- Produces: `GET /api/review/queue?status=PROPOSED` (paged), `GET /api/review/payments/{id}` (payment, check image URL, proposal, low-confidence flags), `PUT /api/review/payments/{id}` (edit fields), `POST .../links` (link invoice with amount), `DELETE .../links/{invoiceId}` (unlink), `POST .../approve`, `POST .../reopen`, `POST .../unmatched`. Approve requires every allocation to sum to the payment amount or an explicit overpayment or underpayment confirmation. Reopen is refused once status is `EXPORTED`. Every change writes an `AuditLog` row. Approving reduces `Invoice.remaining`, and reopening restores it.

- [ ] **Step 1: Write failing tests:** `approve_reduces_invoice_remaining`, `reopen_restores_invoice_remaining`, `reopen_exported_is_refused`, `unlink_removes_allocation_and_audits`, `approve_with_unconfirmed_difference_is_refused`, `edit_payer_is_audited`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement** service and controller.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 13: Output profiles and export

**Files:**
- Create: `profile/OutputProfile.java`, `export/ExportService.java`, `export/CsvWriter.java`, `export/XlsWriter.java`
- Test: `export/ExportServiceTest.java`

**Interfaces:**
- Produces: `OutputProfile(id, name, format{CSV,XLS,XLSX}, delimiter, header, dateFormat, encoding, columns: List<ColumnSpec(field, label)>)` with fields from `ExportField{PAYMENT_DATE, PAYMENT_REF, PAYER, CUSTOMER_REF, CUSTOMER_NAME, INVOICE_NO, APPLIED_AMOUNT, PAYMENT_AMOUNT, CURRENCY, MATCH_CASE, STATUS}`. `ExportService.export(Long outputProfileId) -> Path` writes to `OUTBOUND_PATH`, one row per approved allocation, marks payments `EXPORTED`. Re-export is allowed and adds `reExport=true` in the audit entry.

- [ ] **Step 1: Write failing tests:** `split_payment_exports_one_row_per_invoice`, `only_approved_allocations_exported`, `columns_follow_profile_order_and_labels`, `delimiter_header_dateformat_encoding_honored`, `export_marks_payments_exported`, `reexport_is_flagged_in_audit`, `xls_and_csv_contain_same_rows`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement** writers and service.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 14: Admin APIs for profiles and users

**Files:**
- Create: `admin/UserAdminController.java`, `profile/ProfileController.java`
- Test: `admin/AdminApiTest.java`

**Interfaces:**
- Produces: CRUD on `/api/admin/users`, `/api/admin/input-profiles`, `/api/admin/output-profiles`, plus import and export of a profile as JSON file. `GET /api/admin/plugins` and `PUT /api/admin/plugins/{id}/enabled` backed by `ParserRegistry`. All admin only, all audited.

- [ ] **Step 1: Write failing tests:** `plugin_list_shows_load_error_and_disable_works`, `admin_creates_disables_and_resets_user`, `profile_json_export_then_import_round_trips`, `reviewer_blocked_on_all_admin_endpoints`, `changes_are_audited`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement** controllers.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 15: React front end, review screen

**Files:**
- Create: `frontend/package.json`, `frontend/src/App.tsx`, `frontend/src/pages/Login.tsx`, `frontend/src/pages/ReviewQueue.tsx`, `frontend/src/pages/ReviewDetail.tsx`, `frontend/src/api.ts`
- Test: `frontend/src/pages/ReviewDetail.test.tsx`

**Interfaces:**
- Consumes: the review API from Task 12.
- Produces: queue list, and a detail screen showing the check image beside the proposal, highlighted low-confidence fields, editable fields, link and unlink buttons, a difference banner (over, under, split, multi-payment), and Approve, Skip, Mark unmatched actions.

- [ ] **Step 1: Write failing tests:** `low_confidence_field_is_highlighted`, `unlink_calls_api_and_updates_list`, `approve_disabled_until_difference_confirmed`, `difference_banner_shows_case_and_amount`.
- [ ] **Step 2: Run** `npm test`. Expected: FAIL.
- [ ] **Step 3: Implement** the pages with React 18 and Vite.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 16: React front end, admin and import screens

**Files:**
- Create: `frontend/src/pages/admin/Users.tsx`, `Profiles.tsx`, `Settings.tsx`, `frontend/src/pages/Imports.tsx`, `frontend/src/pages/Export.tsx`
- Test: `frontend/src/pages/admin/Settings.test.tsx`

**Interfaces:**
- Consumes: APIs from Tasks 5, 8, 13 and 14.
- Produces: admin screens for all settings groups in `docs/design.md` (including a plugin list with enable toggle and load errors), an import page showing job status, and an export page choosing an output profile. Admin menu hidden for reviewers.

- [ ] **Step 1: Write failing tests:** `admin_menu_hidden_for_reviewer`, `settings_form_rejects_negative_tolerance`, `import_page_shows_duplicate_status`.
- [ ] **Step 2: Run tests.** Expected: FAIL.
- [ ] **Step 3: Implement** screens.
- [ ] **Step 4: Run tests.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 17: Packaging, README, end-to-end check

**Files:**
- Modify: `docker-compose.yml`, `README.md`
- Create: `backend/src/test/java/com/openreconcile/EndToEndTest.java`

**Interfaces:**
- Produces: `docker compose up` starts db, backend, and frontend with `inbound/` and `outbound/` mounted. README documents setup, admin bootstrap variables, profiles, and folder use.

- [ ] **Step 1: Write failing test** `end_to_end_us_and_indian_sample_files`: drop a US ACH file and an Indian statement into inbound, import customers and invoices, wait for matching, approve proposals, export, and assert an allocation-level file appears in outbound with the expected rows.
- [ ] **Step 2: Run test.** Expected: FAIL.
- [ ] **Step 3: Wire the packaging and fix gaps found.**
- [ ] **Step 4: Run the full backend and front end suites.** Expected: PASS.
- [ ] **Step 5: Commit.**

### Task 18: Scheduled dependency upgrades

**Files:**
- Modify: files named in `docs/upgrade-plan.md`

**Interfaces:**
- Consumes: `docs/upgrade-plan.md` from Task 1.

- [ ] **Step 1: For each upgrade in the plan, in date order, once the schedule reaches its adoption date:** bump the version.
- [ ] **Step 2: Run** the full backend and front end suites. Expected: PASS. Fix breakage in a separate commit.
- [ ] **Step 3: Commit** each upgrade separately, dated after the real release date.

Tasks 2 to 17 are interleaved with upgrade commits as their dates fall due in the schedule. Insert each Task 18 upgrade at the point where its adoption date arrives.
