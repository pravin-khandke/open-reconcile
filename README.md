<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/logo-dark.svg">
    <source media="(prefers-color-scheme: light)" srcset="docs/assets/logo.svg">
    <img src="docs/assets/logo.svg" alt="open-reconcile" width="620">
  </picture>
</p>

<p align="center"><b>Bank statements in. Confirmed matches out.</b><br>
Open source bank reconciliation for US (ACH, USD) and Indian (NEFT, RTGS, UPI, IMPS) payments.</p>

<p align="center">
  <a href="LICENSE"><img alt="License: Apache 2.0" src="https://img.shields.io/github/license/pravin-khandke/open-reconcile?style=flat-square&amp;color=2E8555"></a>
  <img alt="Java 25" src="https://img.shields.io/badge/Java-25-ED8B00?style=flat-square&amp;logo=openjdk&amp;logoColor=white">
  <img alt="Spring Boot 4" src="https://img.shields.io/badge/Spring_Boot-4.0-6DB33F?style=flat-square&amp;logo=springboot&amp;logoColor=white">
  <img alt="React 19" src="https://img.shields.io/badge/React-19-61DAFB?style=flat-square&amp;logo=react&amp;logoColor=0B1622">
  <img alt="PostgreSQL 18" src="https://img.shields.io/badge/PostgreSQL-18-4169E1?style=flat-square&amp;logo=postgresql&amp;logoColor=white">
  <img alt="Docker Compose" src="https://img.shields.io/badge/Docker_Compose-ready-2496ED?style=flat-square&amp;logo=docker&amp;logoColor=white">
</p>

<p align="center">
  <a href="https://github.com/pravin-khandke/open-reconcile/stargazers"><img alt="GitHub stars" src="https://img.shields.io/github/stars/pravin-khandke/open-reconcile?style=flat-square&amp;logo=github&amp;color=0EA5E9"></a>
  <img alt="Last commit" src="https://img.shields.io/github/last-commit/pravin-khandke/open-reconcile?style=flat-square">
  <img alt="Pull requests welcome" src="https://img.shields.io/badge/PRs-welcome-0EA5E9?style=flat-square">
</p>

<p align="center">
  <img src="docs/assets/splash.png" alt="open-reconcile: import bank files, propose matches, human review, export to your ERP" width="880">
</p>

Open source bank reconciliation. It reads bank statements, ACH files and scanned checks, proposes which open invoices each payment settles, lets a person confirm every match, and writes an allocation file for your ERP. The backend is a Spring Boot REST API on PostgreSQL and the frontend is a React app. It handles US (USD, ACH) and Indian (INR, NEFT, RTGS, UPI, IMPS) payments.

## Features

- Imports from the browser, from the API, or from a watched inbound folder. Built in readers for NACHA (ACH) files, CSV and Excel bank statements through input profiles, and scanned checks with OCR.
- Customers and invoices come in through the same pipeline, with their own input profiles.
- Matching proposes exact matches, splits across several invoices, one payment for several invoices, overpayments and underpayments. Nothing is ever approved automatically.
- MICR and customer alias mappings remember a customer after a reviewer links a payment by hand. A later payment with the same payer alias or MICR is identified as that customer and matched to its open invoices automatically.
- A review screen with the check image, the evidence for each proposal, version checks against two people editing the same payment, and an audit trail.
- Export of one row per confirmed allocation, with output profiles that set the format (CSV, XLS, XLSX), the columns, their order and names.
- Two OCR routes chosen by the `OCR_ENGINE` setting: the built in Tesseract 5 engine, which runs locally with no per page AI cost, or an AI vision route through Spring AI.
- Match history and match audit. Every proposal, link, approval, reopen, expiry and unmatched decision is kept in an immutable `match_history` table. Deterministic rules alone find anomalies such as currency mismatches, impossible amounts, duplicate references, matched returns and invoices paid twice. An optional AI audit adds a second model review when enabled.
- Admin screens for users, settings, profiles and plugins. Reviewers cannot see or open them. The Audit page is available to admins and reviewers.

## Supported inputs

| Input | Formats | How it is read |
| --- | --- | --- |
| Bank statements (USD and INR) | `.csv`, `.xls`, `.xlsx` | Input profile in the admin screens |
| ACH files | `.ach`, `.nacha` | Built in NACHA reader |
| Scanned checks | `.pdf`, `.png`, `.jpg`, `.jpeg`, `.tif`, `.tiff` | Built in `check-ocr` plugin, Tesseract 5 or the Spring AI route |
| Customers and invoices | `.csv`, `.xls`, `.xlsx` | Input profile in the admin screens |

Not built in yet: SWIFT MT940, BAI2 and ISO 20022 CAMT.053. The plugin interface is designed for them (see `docs/design.md`), so open an issue if you need one of those formats.

## Quick start

You need Docker with Compose. Set the first admin before the first start (see the next section), then run:

```
export ADMIN_USERNAME=admin
export ADMIN_PASSWORD='a-long-unique-password'
docker compose up --build -d
```

Open http://localhost:3000 and sign in. Check the API through the web server with:

```
curl http://localhost:3000/api/health
```

Ports:

| Port | What |
| --- | --- |
| 3000 | The web app (nginx). It serves the frontend and forwards `/api/` to the backend. Use this one. |
| 8080 | The backend API directly. Remove this mapping from `docker-compose.yml` in production. |

The images use exact version tags (`node:22.16.0`, `nginx:1.28.0`, `postgres:18.3`, `eclipse-temurin:25.0.3_9-jre`). Image digests are not pinned. `docker compose down` stops the stack and keeps the database volume.

### First admin

The first admin is created at startup from `ADMIN_USERNAME` and `ADMIN_PASSWORD`, and only when the user table is empty. If either variable is empty, nothing is created and nobody can sign in. The username is trimmed and lowercased and must be 3 to 64 characters of a-z, 0-9, dot, dash and underscore. The password must pass the same policy as every other account: at least 12 characters, at most 72 bytes, not blank, not equal to the username and not a common password. When a value breaks a rule the application refuses to start and the log names the rule (never the password), so no weak admin is ever created. Never use a default or shared password. Once you can sign in, change the password in the admin screen and remove both variables from your environment, they are ignored after the first user exists.

### Folders and permissions

`inbound/`, `outbound/`, `plugins/` and `uploads/` in the project folder are mounted into the backend container as `/data/inbound`, `/data/outbound`, `/data/plugins` and `/data/uploads`. The backend runs as user 10001, so these folders must be writable for that user. On Linux either `chown 10001:10001` them or start with your own ids: `APP_UID=$(id -u) APP_GID=$(id -g) docker compose up -d`. Docker Desktop on macOS and Windows maps the owner for you. The folder locations are settings, so an admin can point the application at other paths inside the container.

## The main flow

1. Import customers and invoices, then bank files. Use the Import page, the API, or drop files into `inbound/`.
2. Matching runs by itself after each import (and every 10 minutes) and turns new payments into proposals.
3. A reviewer opens the review queue, checks each proposal and its evidence, edits links if needed, and approves. An over or underpayment needs an explicit confirmation.
4. Choose an output profile on the Export page. The allocation file lands in `outbound/` and the payments become EXPORTED. Your ERP picks the file up from there.

## Importing files

Upload with `POST /api/imports` (multipart, part `file`, optional `inputProfileId` and `currency`). The request must carry the header `X-Requested-With: XMLHttpRequest` and a multipart content type. The answer is HTTP 202 with the import row, and the file is parsed in the background (one import at a time). Follow it with `GET /api/imports` and `GET /api/imports/{id}`. Statuses are QUEUED, RUNNING, DONE, FAILED and DUPLICATE. The limit is 50 MB per file.

You can also drop files into the inbound folder (setting `INBOUND_PATH`, polled every `INBOUND_POLL_SECONDS`). A file placed directly in the folder uses no input profile. A CSV or Excel file placed in a subfolder named like an input profile (`inbound/<profile name>/statement.csv`) uses that profile. Finished files move to `processed/`, failed ones to `failed/` with a `.error.txt` beside them. Hidden files, temporary files (`~`, `.part`, `.tmp`, `.crdownload`) and symlinks are ignored, and a file is read only after its size and modification time stop changing.

Import rules:

- A file with the same SHA-256 as a queued, running or finished import is recorded as DUPLICATE and not parsed again. A failed import can be sent again.
- An import is all or nothing. One bad row fails the whole file and nothing is saved.
- A payment is skipped when its UTR already exists, or its cheque number with the same amount and date, or (ACH only) its trace number with the same amount and date.
- Returns, reversals and debits are saved as UNMATCHED (`proposable = false`) and are never proposed for matching. The duplicate check compares a payment only with payments on the same side, so a return that shares a UTR or cheque number with its original credit is still stored. The original credit is not linked or changed.
- Amounts may have at most 4 decimal places and the currency must be enabled in the settings.
- Known limitation: a statement row with no UTR, cheque number or reference has no row level key, so it is always imported. Two overlapping exports of the same statement can therefore double count such rows (for example two bank fees of the same amount on one day). Import each period once, or give the bank file a reference column.

## Checks and OCR

The built-in plugin `check-ocr` reads scanned checks from `.pdf`, `.png`, `.jpg`, `.jpeg`, `.tif` and `.tiff` files. A PDF gives one payment per page (each page is rendered at 300 DPI), an image file gives one payment. Each payment is stored with source CHECK_OCR and goes to human review like every other import, it is never approved automatically. A page whose amount and date were read is stored as NEW (with low confidence fields flagged), a page where either could not be read is stored as UNMATCHED for manual entry (below).

### OCR routes

The admin setting `OCR_ENGINE` chooses how check pages are read. The default is `TESSERACT`.

| Route | What runs | Cost |
| --- | --- | --- |
| `TESSERACT` | The built in Tesseract 5 engine through tess4j, on the server | None per page |
| `AI` | Spring AI sends the page image to the configured vision model | Per request at the model provider |

- Both routes produce the same fields and confidence attributes. Payments store `ocr.engine` as `TESSERACT` or `AI` next to `ocr.confidence.*` and `ocr.low.*`, and both go through the same review screen and approval checks.
- The local route lets a team process checks without a per page AI service cost. Switch to `AI` for pages where that fits the work, for example blurry or unusual layouts.
- The AI route uses the OpenAI compatible Spring AI starter. Set `AI_API_KEY` and restart the backend. `AI_MODEL` (default `gpt-4o-mini`), `AI_BASE_URL` (default `https://api.openai.com`), `AI_TIMEOUT` (default `60s`) and `AI_MAX_RETRIES` (default `1`) are environment variables. Any OpenAI compatible server, including a local one, works by pointing `AI_BASE_URL` at it and setting any placeholder key.
- The AI answer must be one JSON object. It is parsed strictly: a missing, impossible or non-positive field becomes missing and flagged, never guessed, and the same manual entry rule applies as on the local route. Failures on one page are reported as a warning and the page waits for manual entry.
- If the AI route is selected without `AI_API_KEY` or with an unusable route, an import of a check file fails with `OCR engine not available: <reason>` instead of falling back silently. The admin status endpoint `GET /api/admin/ocr/status` shows the selected route and whether each route is ready without exposing the key.

- The payer, amount, date, check number and MICR line are read from the image. The confidence of each field is stored in `payment.ocr_confidence`, the page number in `payment.source_page` and the MICR line in `payment.micr`. A field under `OCR_LOW_CONFIDENCE` (default 0.70) is flagged for review.
- MICR digits are only approximated by Tesseract (it has no E-13B model). A US routing number is checked with the ABA checksum, but a human must always review the MICR result.
- A page whose amount or date cannot be read is not guessed. It is stored as UNMATCHED with `needs_manual_entry = true` and `proposable = false` (amount 0.00 when the amount is missing, today's date as a placeholder when the date is missing), and it is never deduplicated, so a reviewer can fill it in.
- A numeric date such as 05/06/2025 is read day first for INR and month first for other currencies, and is flagged (`ocr.low.date`) because the order is only assumed.
- Limits for untrusted files: images up to 50 megapixels and 25,000 pixels on a side, PDFs up to 500 pages, no encrypted PDFs, and 60 seconds of OCR per page (`app.ocr.page-timeout-seconds`, the engine stops by itself at that point), 30 minutes of OCR per file, and PDFs that embed an oversized image are refused. A page that runs out of time counts as unreadable, and a file fails after 3 timed out pages in a row.
- The language comes from the setting `OCR_LANGUAGE` (default `eng`, for example `eng+hin`). The Docker image contains English only. To add a language, install its data package in `backend/Dockerfile`, for example `tesseract-ocr-hin` next to `tesseract-ocr-eng`, rebuild, and set `OCR_LANGUAGE` to the codes you installed (`eng+hin`). Outside Docker, install Tesseract 5 and the language data yourself and point `TESSDATA_PREFIX` (or `app.ocr.tessdata-path`) at the tessdata folder. On macOS with Homebrew the libraries in `/opt/homebrew/lib` are found automatically.
- If the engine or the language data is missing, the plugin still loads, and an import of a check file fails with `OCR engine not available: <reason>`.
- Sample files are in `sample-data/checks/` (fictional checks drawn by the tests).

## MICR and customer alias mappings

After a reviewer links an invoice by hand, the review screen asks whether to remember the payment's payer alias, its MICR line or both for that invoice's customer. Saving the mapping stores it in `customer_alias` or `micr_mapping`. The next payment with the same payer alias or MICR key is identified as that customer during candidate search and matched to its open invoices automatically.

- Alias keys ignore case, spacing, punctuation and accents.
- A US MICR key is the 9 digit routing number and account number, so the check number is ignored and the next check from the same account is identified.
- An Indian MICR line carries the cheque number, bank and branch code and transaction code, not the account number, so its key keeps the whole digit sequence. Use a payer alias to map an Indian customer across checks.
- A key belongs to one customer. Saving a key for another customer returns 409 `MAPPING_CONFLICT`. Saving the same mapping again is a no-op.
- Mapping hits use the `CUSTOMER_ALIAS` and `MICR_MAPPING` match reasons. Ambiguous mappings that point to two different customers are skipped. The matching job still only proposes a match, and a person approves it.

The API and rules are in [docs/payment-mappings.md](docs/payment-mappings.md). The endpoints are `POST /api/review/payments/{id}/mappings` and `GET /api/review/mappings` under the admin and reviewer review API.

## Match history and audit

Every match action is written to the immutable `match_history` table in the same transaction as the change. Proposals from the matching job, links and unlinks by reviewers, approvals, reopens, unmatched decisions, stale or edited proposal expiries all keep a complete JSON snapshot of the payments, invoices (with customer names and remaining balances), allocations, evidence and the settings in force. The snapshot is queryable by payment, invoice, proposal and event. Nothing updates or deletes a history row.

The Audit page (and `/api/audit/**`) lists the history, runs the audit, and lets a person acknowledge or dismiss each finding. Running an audit never changes a payment, a match or an invoice. A finding is only a flag.

- **Deterministic rules** always run first, with no AI and no network. They are pure checks over the active match snapshots: amount mismatch, missing allocations, currency mismatch, allocations above the invoice amount, zero or negative amounts, returns or non proposable payments matched, manual entry payments matched, low confidence matches, low OCR confidence fields without acknowledgement, payer name not resembling the customer, payment before the invoice, dates outside the window, decimal or digit slips (a factor of ten), unbalanced splits, future dated payments, too many invoices in a split, duplicate references or check numbers, duplicate payments, invoices over-allocated across approved matches, duplicate invoice numbers, a payment in more than one active match, and allocation or payment status disagreeing with the event. The full list with codes is in `docs/match-audit.md`.
- **AI audit** is optional and off by default. Set `AI_AUDIT_ENABLED=true` in the admin settings and provide `AI_API_KEY` to enable it. It sends a compact JSON summary of the most recent active matches (at most `AI_AUDIT_MAX_RECORDS`, default 50) to the configured model through Spring AI and validates every finding against the ids it was shown, dropping anything it cannot tie to a real match. A failed or unavailable AI call is recorded on the run and never hides the deterministic findings.
- Findings keep a stable key so running the audit again updates the existing finding (`timesSeen`) instead of duplicating it. Acknowledging or dismissing a finding records who, when and an optional note in the audit log.

## Profiles

An input profile tells the importer how to read a CSV or Excel file: the kind (`BANK_STATEMENT`, `INVOICES` or `CUSTOMERS`), the delimiter, whether there is a header row, the date format, and a column mapping from fields (`DATE`, `AMOUNT`, `CURRENCY`, `UTR`, `CHEQUE_NO`, `NARRATION`, `PAYER`, `INVOICE_NO`, `DUE_DATE`, `CUSTOMER_REF`, `CUSTOMER_NAME`) to the column names or numbers of the file. A bank statement profile needs at least `AMOUNT` and `DATE`. An invoice profile needs `INVOICE_NO`, `CUSTOMER_REF`, `AMOUNT` and `DATE`. A customer profile needs `CUSTOMER_REF` and `CUSTOMER_NAME`. For the inbound folder, create a subfolder with the same name as the profile (`inbound/India Bank/statement.csv`). Profiles can be exported and imported as JSON files in the admin screen.

An output profile describes the file for your ERP: format (CSV, XLS or XLSX), delimiter, header row, date format, encoding, and the columns in order with their labels. The available fields are `PAYMENT_DATE`, `PAYMENT_REF`, `PAYER`, `CUSTOMER_REF`, `CUSTOMER_NAME`, `INVOICE_NO`, `APPLIED_AMOUNT`, `PAYMENT_AMOUNT`, `CURRENCY`, `MATCH_CASE` and `STATUS`. A profile called Default CSV exists from the start.

The folder `sample-data/` has fictional files to try this out: `customers.csv`, `invoices.csv`, `us-bank-statement.csv`, `in-bank-statement.csv`, `sample.ach` and `sample-returns.ach`.

## Plugins

A plugin is a JAR that teaches the application one more file format. Put it in the plugins folder (`plugins/`, setting `PLUGIN_PATH`) and restart. Admins can see the loaded plugins and switch each one on or off. Plugins are not sandboxed and run with the rights of the application, so install only code you trust. How to write one is in [docs/plugins.md](docs/plugins.md).

## Settings

Admins change these in the Settings screen. Every change is audited and takes effect without a restart.

| Group | Settings |
| --- | --- |
| Matching | `AMOUNT_TOLERANCE`, `DATE_WINDOW_DAYS`, `MAX_SPLIT_INVOICES`, `CONFIDENCE_HIGH`, `CONFIDENCE_LOW` |
| Currencies | `ENABLED_CURRENCIES` (default INR,USD), `DEFAULT_CURRENCY` |
| Folders | `INBOUND_PATH`, `OUTBOUND_PATH`, `OUTBOUND_FILE_MODE`, `PLUGIN_PATH`, `INBOUND_POLL_SECONDS` |
| OCR | `OCR_LANGUAGE`, `OCR_LOW_CONFIDENCE`, `OCR_ENGINE` (`TESSERACT` or `AI`, default `TESSERACT`) |
| Audit | `AI_AUDIT_ENABLED` (default `false`), `AI_AUDIT_MAX_RECORDS` (default 50) |
| Data | `RETENTION_DAYS` (default 365) |

Startup values come from environment variables: `DB_URL`, `DB_USER`, `DB_PASSWORD`, `ADMIN_USERNAME`, `ADMIN_PASSWORD`, `SESSION_COOKIE_SECURE`, `FORWARD_HEADERS_STRATEGY`, `APP_STORAGE_DIR`, `APP_RETENTION_CRON`, `APP_MATCHING_CRON`, `AI_API_KEY`, `AI_MODEL`, `AI_BASE_URL`, `AI_TIMEOUT` and `AI_MAX_RETRIES`.

## Security notes

- Serve the app over HTTPS and set `SESSION_COOKIE_SECURE=true` so the session cookie gets the Secure flag. Keep `FORWARD_HEADERS_STRATEGY=framework` (the compose default) so the backend trusts the headers of the web server in front of it. If a TLS proxy sits in front of the bundled nginx, change `X-Forwarded-Proto` in `frontend/nginx.conf` to pass the proxy's value.
- Login throttling is not built in. Put a rate limit on the login path in your reverse proxy or firewall.
- Cross site request forgery is handled by a same site session cookie and by requiring the header `X-Requested-With: XMLHttpRequest` on every state changing call except login and logout. The login form is protected by the credentials themselves, and logout only ends the caller's own session. Any API client you write must send the header on all other POST, PUT and DELETE calls.
- The nginx image sends `nosniff`, `X-Frame-Options: DENY`, a strict Referrer-Policy and a Content-Security-Policy that allows only the same origin.
- Reviewers can import, review and export but cannot open or call anything under `/api/admin`.
- Back up the PostgreSQL database and the `uploads/` folder. The database has the payments, invoices, audit log and settings. The uploads are the original files.
- Upgrading an existing PostgreSQL 17 volume to 18: the 18 image stores data under `/var/lib/postgresql/18/docker` and the compose volume is mounted at `/var/lib/postgresql`. Dump and restore, or use `pg_upgrade`. Do not reuse a 17 data directory in place.
- Input files must be UTF-8. Other encodings are not detected or converted.
- Change the database password in `docker-compose.yml` (both places) for anything beyond a local trial.

## India notes

INR is enabled by default. Amounts with lakh grouping such as `1,25,000.50` and `45,67,890.25` are read correctly, and so are dates in `dd/mm/yyyy` form when the input profile says so. The UTR of NEFT, RTGS, UPI and IMPS transfers is stored on the payment, used to skip duplicate imports, and used as a strong signal when it equals an invoice number. A numeric date on a scanned check is read day first for INR and month first for other currencies, and is flagged for review. Indian banks use many layouts, so each bank is covered by an input profile or a plugin.

## Operations

Retention: the original uploads are kept under `APP_STORAGE_DIR` (default `/data/uploads`) and deleted by a daily job (03:15, change with `APP_RETENTION_CRON`) once they are older than `RETENTION_DAYS`. Payments, invoices, import rows and the audit log are kept.

Export: `POST /api/export` (admin or reviewer) writes every APPROVED payment to `OUTBOUND_PATH` with an output profile (one row per confirmed allocation) and marks the payments EXPORTED. The file is written as a hidden `.export-<n>.tmp`, the database commit happens, and only then the file is renamed to `<profile>_<yyyyMMdd-HHmmss>_<batchId>.<csv|xls|xlsx>`, so a visible file always belongs to a committed batch. Point the ERP pickup at that folder and ignore names that start with a dot. If the rename fails the call answers 500 PUBLISH_FAILED with the batch id (the payments stay EXPORTED): fix the folder and call `POST /api/export/batches/{id}/re-export`, or restart the application (it publishes pending batches and removes orphan temp files at startup). `OUTBOUND_FILE_MODE` (default `0640`, octal) sets the permissions of the files on POSIX file systems. CSV cells that start with `=`, `+`, `-`, `@`, tab or CR get a leading `'` (formula injection), Excel cells keep the text and use the quote prefix style.

At startup the application publishes export batches that are still pending, and removes orphan temporary files. A matching run also happens every 10 minutes (`APP_MATCHING_CRON`, a dash switches it off).

## Development

Requires JDK 25 or newer, Maven, Node 22 and Docker (the backend tests start PostgreSQL through Testcontainers).

```
mvn test                         # backend, whole reactor (includes the end to end test)
cd frontend && npm test          # frontend unit tests
cd frontend && npm run typecheck
cd frontend && npm run build
```

To work on the frontend, start PostgreSQL (for example `docker compose up -d db`), then run the backend with `mvn -pl backend spring-boot:run`. Set `ADMIN_USERNAME` and `ADMIN_PASSWORD`, and `APP_STORAGE_DIR` if uploads should live outside `/data/uploads`. After signing in, change the inbound, outbound and plugin folder paths in the admin Settings screen. Then run `npm run dev` in `frontend/`. The dev server listens on http://localhost:5173 and proxies `/api` to port 8080.

OCR needs Tesseract 5 with the language data on the machine that runs the backend. On macOS use `brew install tesseract`, on Debian or Ubuntu `apt install tesseract-ocr tesseract-ocr-eng`. Tests that do not read images run without it.

## Known limitations

- There is no invoice search endpoint, so the review screen links an invoice by its id.
- An Indian MICR mapping recognises the same check again, not another check of the same customer, because the Indian MICR line has no account number. Use a payer alias for that. US MICR mappings identify the account across check numbers.
- Invoice PDFs are not read, there is no OCR for invoices.
- The AI OCR route and the AI audit send data to the configured model provider. The local Tesseract route and deterministic audit do not.
- A Bank of America plugin is not shipped until a real sample layout is available.
- A return or reversal is stored, but it is not linked back to its original credit.
- Settings are last write wins. Two admins saving at once overwrite each other.
- Input profiles have no charset option, files must be UTF-8.
- An ACH file dropped in the inbound folder is read as USD. Use the upload form to choose another currency.
- On a multi-payment proposal, one low-confidence acknowledgment covers every payment in the group, but the review screen shows only the opened payment's flagged fields. If approval is refused for a partner payment, open that payment and approve from there. Its flagged fields are shown there.
- A difference within `AMOUNT_TOLERANCE` counts as balanced, so an invoice can keep a small remainder without a confirmation. Link the remainder explicitly or set the tolerance to zero if invoices must close exactly.

## License

This project is licensed under the Apache License, Version 2.0. See [LICENSE](LICENSE).
