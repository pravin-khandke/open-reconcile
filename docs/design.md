# open-reconcile: Design

## Intent and why

Companies that receive payments by bank transfer and check spend hours matching each payment to customers and invoices by hand. open-reconcile is an open-source web application one company deploys for itself. It must work for US banks (ACH, checks) and Indian banks (NACH, NEFT, RTGS, UPI, IMPS, cheques). It ingests customer data, invoice data, ACH files and check information, proposes matches, lets a person confirm or correct them, and exports approved results for the company's ERP.

The goal is to cut manual matching effort. The person stays in control: nothing is exported until a human approves it.

## Goals

- Upload customer lists, invoice lists, NACHA ACH files, check images or PDFs, and bank statement CSVs.
- OCR scanned checks and image or PDF invoices.
- Propose matches between payments and invoices, labeled as exact, overpayment, underpayment, split (one payment to many invoices) or multi-payment (one invoice paid by many payments).
- A review screen where the user sees the source (including the check image), corrects fields, and links or unlinks customers and invoices, then approves.
- Configurable input profiles (file type plus column mapping) and output profiles (format, columns, order, names).
- Export approved results as CSV or XLS.
- One-command self-hosting.
- Inbound and outbound folders. Files received from banks are dropped into an `inbound` folder and picked up automatically. Exports are written to an `outbound` folder. Upload through the web UI also works. Both paths feed the same import pipeline.
- Indian bank support: INR, bank statement files (CSV and XLS) from Indian banks through input profiles, payment reference numbers (UTR for NEFT, RTGS and IMPS, UPI reference) used as strong match keys, cheque numbers with the 9-digit MICR code, and Indian date and number formats (dd/mm/yyyy, lakh grouping on input).
- Scale target: 50,000 open invoices and 5,000 payments a month.
- Worldwide use through file-type plugins (see File-type plugins).
- An admin area where an admin sets all configuration through the UI, with no file editing or redeploy needed (see Admin configuration).

## File-type plugins

The application is meant for use worldwide, so bank file formats cannot be hardcoded. Each file type is handled by a plugin, for example Bank of America ACH, a generic NACHA file, an Indian bank statement, or later MT940, BAI2 and ISO 20022 camt.053.

- A plugin turns one bank file into the application's common records (payments, plus invoices and customers for those file types). It also says which files it can read, so the system can pick the right plugin for a dropped file.
- The built-in NACHA parser and the tabular (CSV and XLS) importer are themselves plugins using the same interface. They are not special cases.
- Plugins are Java JAR files placed in a `plugins` folder, mounted like `inbound` and `outbound`. They load at startup. No change to the core application is needed to add a bank.
- The admin area lists loaded plugins with name, version and supported file types, and lets an admin enable or disable each one. A plugin that fails to load is shown with its error and does not stop the application.
- Plugin output goes through the same import pipeline as everything else: duplicate detection, return entry handling, and human review. A plugin cannot skip approval.
- Version one ships the NACHA and tabular plugins, plus one Bank of America ACH plugin as the worked example for plugin authors. Other formats are future plugins.
- A short plugin author guide lives in `docs/plugins.md`.

My calls: Java ServiceLoader jars rather than scripts, because the core is Java and it keeps plugins fast and typed. Plugins run inside the application process, so an admin should only install plugins they trust. Currencies are not limited to INR and USD: admins enable any ISO 4217 currency, still with no conversion.

## Admin configuration

Only admins can open this area. Reviewers cannot see or change any of it. Every change is logged with user and time.

Settings an admin controls (the list is my proposal, to be confirmed):

- **Users and roles:** create, disable, reset passwords, assign admin or reviewer.
- **Input profiles:** file type, column mapping, per bank (US and Indian).
- **Output profiles:** format, columns, order, names, delimiter, header, date format, encoding.
- **Folders:** inbound and outbound folder paths, how often inbound is checked, what happens to processed and failed files.
- **Matching:** amount tolerance, confidence thresholds, date window, maximum invoices combined in one split, which match cases are suggested.
- **Currencies:** enabled ISO 4217 currencies (default INR, USD) and the default currency.
- **Plugins:** view loaded plugins and enable or disable each one.
- **OCR:** language, confidence level below which a field is highlighted.
- **Data:** retention period for uploaded files and check images.

Defaults ship with sensible values so the system works before an admin changes anything. The first admin is created from an environment variable at first start.

## Non-goals

- Multi-company hosting, sign-up, billing.
- Auto-approving any match without a human.
- Writing back to ERPs through APIs. Export files only.
- Payment processing or moving money.
- Formulas or scripting in output profiles.

## Anti-goals

- A tool that exports wrong matches silently. A wrong confident guess is worse than a blank.
- Needing paid cloud services or sending financial data off the user's machine.
- A setup so heavy that a small company cannot run it.

## Constraints

- Single company per installation. Simple login with roles (admin, reviewer).
- Project rule: use only libraries and versions available on each commit's date.
- The project is built as a simulated history from 1 October 2024 to 29 April 2026 (see Simulated history and upgrade plan). Early versions are limited to what existed then (for example Java 21, Spring Boot 3.3.x, PostgreSQL 17, React 18).
- Commit rules live in `CLAUDE.md` (daily limits, weekend and evening bias, no Claude attribution). `CLAUDE.md` is never committed.
- All documentation lives in `docs/` and is committed there.
- Open-source friendly licenses only.

## Simulated history and upgrade plan

The owner wants the project built as if developed over time. Commits are dated from 1 October 2024 forward under the `CLAUDE.md` rules. Library versions advance as real releases appear.

- Before the first commit, the builder produces an upgrade plan: a dated table of each dependency's real release dates (Spring Boot, Java, PostgreSQL, React, Vite, Tesseract wrapper, PDF and Excel libraries, Flyway, and so on) and the planned date to adopt each upgrade.
- The plan is kept in `docs/upgrade-plan.md` and committed.
- Each commit uses only versions released on or before its date. Upgrades are their own commits, dated after the release, and the build and tests must pass after each.
- Release dates are verified from the package registries, not memory.
- Because history is simulated, the builder also plans the feature order so each dated commit leaves the project in a working state.

## Approaches considered

1. **Spring Boot with server-rendered pages (Thymeleaf and HTMX).** One deployable. Simplest to host and maintain. Less suited to very rich interactions.
2. **Spring Boot REST API plus a separate React front end.** Best interactivity and a reusable API. Two projects to build and deploy.
3. **Spring Boot with Vaadin.** Single language. Heavier, less familiar to the wider community.

**Picked: option 2.** Chosen by the project owner. The API-first shape fits the review screen (image viewer, link and unlink actions) and leaves room for other integrations. Cost accepted: two codebases, mitigated by shipping both together in Docker Compose.

## Decisions made together

- Back end: Spring Boot on Java, PostgreSQL. Front end: React.
- Search is layered, as specified by the owner:
  - Exact and structured filters on amount, date window, customer ID, invoice number (B-tree indexes, SQL).
  - Trigram fuzzy search for candidate generation (`pg_trgm`).
  - Edit distance and phonetic scoring (`fuzzystrmatch`).
  - Token and Jaro-Winkler scoring in Java for reordered names and missing middle names.
  - Full-text search on narrations and memos (`tsvector` with a GIN index).
- Every proposal needs user confirmation. The five match cases above are all handled.
- Users define input profiles and output profiles.
- ACH files use the NACHA fixed-width format.

## My calls (not yet confirmed by the owner)

- Parse NACHA files with a built-in parser. OCR is only for scanned checks and image or PDF invoices.
- Indian bank files have no single standard layout, so they come in as statement CSV or XLS through input profiles. UTR, UPI reference and cheque number are mapped fields and are matched exactly first, then searched in narrations.
- Currency: INR and USD, one currency per payment, no conversion. Amounts use exact decimal types. Rounding and short-pay tolerance is a setting.
- Checks: OCR alone creates the payment, one check per page. Remittance stubs are later work.
- Export unit: one row per payment-to-invoice allocation, so splits and multi-payment cases fit ERP imports.
- Input formats: CSV and XLS/XLSX. Sample files go in the repo as test data.
- Lifecycle: re-uploads and re-dropped files are detected by file hash and record keys. Approved items can be reopened until exported. Exported items can be re-exported with a flag. Unmatched items carry forward. Partially paid invoices track a remaining balance.
- Login: local username and password, first admin from an environment variable. HTTPS comes from a reverse proxy. Uploads and exports live on Docker volumes, with the inbound and outbound folders mounted from the host.
- Output profiles also set delimiter, header on or off, date format and encoding. No preset ERP profiles in version one.
- Self-hosted OCR with Tesseract. No paid APIs.
- Vector search (`pgvector`) and any LLM assistance are out of version one. They can be added behind the same scoring interface later.
- OCR and matching run as background jobs. Uploads return immediately and the UI shows progress.
- Low-confidence OCR fields are highlighted on the review screen.
- Every manual change is logged with user and time.
- Profiles are stored in the database and can be exported and imported as files.
- Output fields come from a fixed list of known fields. Users choose, order and rename them.
- Roles: admin (profiles, users, settings) and reviewer (review, approve, export).

## Left to the builder

- Exact schema and indexes.
- Scoring weights and confidence thresholds for each match case.
- The algorithm for finding invoice combinations that fit a payment amount, and its limits on combination size.
- OCR preprocessing and the MICR line reading approach for checks.
- API shape, project layout, test strategy, build and Docker setup.
- Library selection within the date constraint.
