# open-reconcile

Open source bank reconciliation: a Spring Boot REST API on PostgreSQL, with a React frontend to follow.

## Quick start

```
docker compose up --build
```

The API listens on http://localhost:8080. Check it with:

```
curl http://localhost:8080/api/health
```

Files are exchanged through four folders mounted into the backend container: `inbound/` (statements and ledger exports), `outbound/` (generated output), `plugins/` (parser plugins) and `uploads/` (a copy of every received file, see retention below).

Session cookie settings: set `SESSION_COOKIE_SECURE=true` when serving over HTTPS (default `false` for local use), and `FORWARD_HEADERS_STRATEGY` (default `native`) so the app honours `X-Forwarded-*` headers from a TLS-terminating proxy.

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

The built-in plugin `check-ocr` reads scanned checks from `.pdf`, `.png`, `.jpg`, `.jpeg`, `.tif` and `.tiff` files. A PDF gives one payment per page (each page is rendered at 300 DPI), an image file gives one payment. The OCR engine is Tesseract 5 through tess4j. Each payment is stored with source CHECK_OCR and goes to human review like every other import, it is never approved automatically. A page whose amount and date were read is stored as NEW (with low confidence fields flagged), a page where either could not be read is stored as UNMATCHED for manual entry (below).

- The payer, amount, date, check number and MICR line are read from the image. The confidence of each field is stored in `payment.ocr_confidence` and the page number in `payment.source_page`. A field under `OCR_LOW_CONFIDENCE` (default 0.70) is flagged for review.
- MICR digits are only approximated by Tesseract (it has no E-13B model). A US routing number is checked with the ABA checksum, but a human must always review the MICR result.
- A page whose amount or date cannot be read is not guessed. It is stored as UNMATCHED with `needs_manual_entry = true` and `proposable = false` (amount 0.00 when the amount is missing, today's date as a placeholder when the date is missing), and it is never deduplicated, so a reviewer can fill it in.
- A numeric date such as 05/06/2025 is read day first for INR and month first for other currencies, and is flagged (`ocr.low.date`) because the order is only assumed.
- Limits for untrusted files: images up to 50 megapixels and 25,000 pixels on a side, PDFs up to 500 pages, no encrypted PDFs, and 60 seconds of OCR per page (`app.ocr.page-timeout-seconds`, the engine stops by itself at that point), 30 minutes of OCR per file, and PDFs that embed an oversized image are refused. A page that runs out of time counts as unreadable, and a file fails after 3 timed out pages in a row.
- The language comes from the setting `OCR_LANGUAGE` (default `eng`, for example `eng+hin`). The Docker image contains English only. To add a language, install its data package in `backend/Dockerfile`, for example `tesseract-ocr-hin` next to `tesseract-ocr-eng`, rebuild, and set `OCR_LANGUAGE` to the codes you installed (`eng+hin`). Outside Docker, install Tesseract 5 and the language data yourself and point `TESSDATA_PREFIX` (or `app.ocr.tessdata-path`) at the tessdata folder. On macOS with Homebrew the libraries in `/opt/homebrew/lib` are found automatically.
- If the engine or the language data is missing, the plugin still loads, and an import of a check file fails with `OCR engine not available: <reason>`.
- Sample files are in `sample-data/checks/` (fictional checks drawn by the tests).

Retention: the original uploads are kept under `APP_STORAGE_DIR` (default `/data/uploads`) and deleted by a daily job (03:15, change with `APP_RETENTION_CRON`) once they are older than `RETENTION_DAYS`. Payments, invoices, import rows and the audit log are kept.

Export: `POST /api/export` (admin or reviewer) writes every APPROVED payment to `OUTBOUND_PATH` with an output profile (one row per confirmed allocation) and marks the payments EXPORTED. The file is written as a hidden `.export-<n>.tmp`, the database commit happens, and only then the file is renamed to `<profile>_<yyyyMMdd-HHmmss>_<batchId>.<csv|xls|xlsx>`, so a visible file always belongs to a committed batch. Point the ERP pickup at that folder and ignore names that start with a dot. If the rename fails the call answers 500 PUBLISH_FAILED with the batch id (the payments stay EXPORTED): fix the folder and call `POST /api/export/batches/{id}/re-export`, or restart the application (it publishes pending batches and removes orphan temp files at startup). `OUTBOUND_FILE_MODE` (default `0640`, octal) sets the permissions of the files on POSIX file systems. CSV cells that start with `=`, `+`, `-`, `@`, tab or CR get a leading `'` (formula injection), Excel cells keep the text and use the quote prefix style.

## Development

Requires JDK 21 or newer and Docker (the tests start PostgreSQL through Testcontainers).

```
mvn test
```
