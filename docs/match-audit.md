# Match history and match audit

## Why

A reconciliation system must be able to answer what was matched, by whom, from which data, and why. A reviewer also needs help spotting matches that look wrong before they are exported to an ERP. open-reconcile keeps every matching action in an immutable history table and audits that history with deterministic rules. An optional AI audit is available as a second opinion for teams that want it. Neither the rules nor the AI audit ever change a payment, an invoice or a match. A person decides what to do with a finding.

## Match history

Migration `V18__match_history.sql` creates `match_history`, `match_history_payment` and `match_history_invoice`. The recorder writes a row in the same transaction as the change, so a refused or rolled back action leaves no row.

Every row stores:

- the event and, when there is one, the proposal id, match case, confidence, difference and warning flag
- the actor and the source (`MATCHING_JOB` or `REVIEWER`)
- total payment amount, total allocated amount and currency for fast filtering
- a JSONB `payload` with copies of the payments, invoices (including customer name, external reference and remaining amount), allocations, evidence, the matching settings in force, the event extras and a timestamp
- lookup rows in `match_history_payment` and `match_history_invoice` for filtering by payment or invoice

Events:

| Event | Written when |
| --- | --- |
| `PROPOSED` | The matching job saves a new proposal |
| `LINKED` | A reviewer links an invoice or creates a match by hand |
| `UNLINKED` | A reviewer removes an invoice link |
| `APPROVED` | A reviewer approves the match. Extras hold the overpayment, underpayment and low confidence acknowledgements and the invoice remaining changes |
| `REOPENED` | An approved payment is reopened, or a payment marked unmatched by a reviewer is sent back to NEW |
| `UNMATCHED` | A reviewer marks a payment unmatched |
| `EXPIRED` | The matching job drops a stale proposal, or an edit of the payment drops its proposal |
| `EXPORTED` | Reserved for export events |

The history is append only. Deleting a payment or an invoice cascades only its lookup rows, the snapshot in `payload` stays.

The audit looks at the latest history row of each proposal whose latest event is an active match (`PROPOSED`, `LINKED`, an `UNLINKED` that kept the proposal, `REOPENED`, `APPROVED` or `EXPORTED`). Unmatched, expired and dropped rows remain in the history but are not audited as live matches.

## Deterministic rules

Deterministic rules are plain Java components in `com.openreconcile.audit.rules`. They are pure functions of the match snapshots and the audit date. They never call a model, never use the network and always return the same findings for the same input. `RuleRegistry` rejects two rules with the same code at startup.

| Code | Severity | What it checks |
| --- | --- | --- |
| `AMOUNT_MISMATCH` | WARNING for pending, CRITICAL for approved | Allocations above the payment, a payment larger than its allocations without `confirmedOverpayment`, or an invoice left partly paid by an approved match without `confirmedUnderpayment` |
| `MISSING_ALLOCATION` | CRITICAL | A payment in a match with no invoice allocation |
| `CURRENCY_MISMATCH` | CRITICAL | Payment and invoice currencies differ |
| `ALLOCATION_EXCEEDS_INVOICE` | CRITICAL | Allocations of one match to an invoice add up to more than the invoice amount |
| `ZERO_OR_NEGATIVE_AMOUNT` | CRITICAL | A payment, allocation or invoice amount is zero or negative |
| `NON_PROPOSABLE_MATCHED` | CRITICAL | A return, reversal, debit or unreadable payment is matched |
| `MANUAL_ENTRY_MATCHED` | CRITICAL | A payment that still needs manual entry is matched |
| `LOW_CONFIDENCE_MATCH` | WARNING | Match confidence is below `CONFIDENCE_LOW` |
| `LOW_OCR_CONFIDENCE` | WARNING for pending, CRITICAL for approved without acknowledgement | An OCR payment has low confidence fields |
| `PAYER_NAME_MISMATCH` | WARNING | Payer name similarity to the customer name is below 0.65 |
| `PAYMENT_BEFORE_INVOICE` | WARNING, CRITICAL beyond the date window | Payment date is before the invoice issue date |
| `DATE_OUTSIDE_WINDOW` | WARNING | Payment date is more than `DATE_WINDOW_DAYS` before the issue date or after the due date |
| `AMOUNT_SCALE_MISMATCH` | CRITICAL | Payment and allocated amount differ by about 10x, 100x or 1000x, within 2 percent |
| `UNBALANCED_SPLIT` | WARNING | A split is flagged or its difference exceeds the amount tolerance |
| `PAYMENT_FUTURE_DATED` | WARNING | Payment date is after the audit date |
| `SPLIT_TOO_MANY_INVOICES` | WARNING | One payment is allocated to more invoices than `MAX_SPLIT_INVOICES` |
| `DUPLICATE_REFERENCE` | WARNING | Two matched payments share a UTR, reference or check number. A check number only counts with the same amount and currency |
| `DUPLICATE_PAYMENT` | WARNING | Two matched payments from the same payer, amount, currency and date have no reference to tell them apart |
| `INVOICE_OVER_ALLOCATED` | CRITICAL | Confirmed allocations to one invoice across approved matches add up to more than the invoice amount |
| `DUPLICATE_INVOICE_NUMBER` | WARNING | The same invoice number is used by different invoice ids |
| `DUPLICATE_PAYMENT_MATCH` | CRITICAL | One payment appears in more than one active proposal |
| `ALLOCATION_STATUS_MISMATCH` | WARNING for pending, CRITICAL for approved | An allocation status disagrees with the event (PROPOSED for pending, CONFIRMED for approved) |
| `PAYMENT_STATUS_MISMATCH` | WARNING for pending, CRITICAL for approved | A payment status disagrees with the event |

Rules read thresholds from the snapshot, so changing a setting later does not rewrite how an older match is judged.

## AI audit

The AI audit is optional and off by default. It runs only when all of these are true:

1. the run requests it (`useAi` is not false)
2. `AI_AUDIT_ENABLED` is `true` in the admin settings
3. `AI_API_KEY` is set for the backend

`AiAuditInput` builds a compact JSON array of the latest `AI_AUDIT_MAX_RECORDS` active matches. It contains ids, amounts, currencies, dates, names, references, statuses and allocation data, with long narrations cut to 300 characters. It contains no check images, bank files or secrets. `SpringAiMatchAuditor` sends this through Spring AI's `ChatClient` with `AiAuditPrompt`. The model must answer only with a JSON object listing findings. `AiAuditParser` then validates each finding:

- the referenced proposal or payment must exist in the input, otherwise the finding is dropped
- an invoice id not present in that snapshot is cleared
- rule codes are normalized to uppercase and prefixed with `AI_`
- text lengths are capped, duplicates are removed and at most 20 findings are kept

The run records `aiStatus` as `SKIPPED`, `DISABLED`, `UNAVAILABLE`, `DONE` or `FAILED`, together with the model name and a short message. A model failure never hides deterministic findings and never fails the request.

## Findings

`match_audit_finding` stores findings with a stable key over source, rule code, history row, payment, invoice and discriminator. Running the audit again updates the existing finding (`times_seen`, `last_seen_at`, run id) instead of creating a duplicate. A person moves an OPEN finding to ACKNOWLEDGED or DISMISSED with an optional note. That action is written to `audit_log` as `AUDIT_FINDING_ACKNOWLEDGED` or `AUDIT_FINDING_DISMISSED`.

## API

All endpoints are available to admins and reviewers. State changing calls need `X-Requested-With: XMLHttpRequest` and a JSON body.

| Method and path | Purpose |
| --- | --- |
| `GET /api/audit/history?paymentId=&invoiceId=&proposalId=&event=&page=&size=` | Paged history list, newest first |
| `GET /api/audit/history/{id}` | One history row with its full snapshot |
| `GET /api/audit/findings?status=&runId=&page=&size=` | Paged findings, most serious first |
| `GET /api/audit/runs?page=&size=` | Past audit runs |
| `GET /api/audit/runs/{id}` | One run and its findings |
| `GET /api/audit/rules` | Codes and titles of the deterministic rules |
| `POST /api/audit/runs` with `{}` or `{"useAi": true|false}` | Run the audit. Deterministic rules always run |
| `POST /api/audit/findings/{id}/acknowledge` with optional `{"note": "..."}` | Mark a finding acknowledged |
| `POST /api/audit/findings/{id}/dismiss` with optional `{"note": "..."}` | Mark a finding dismissed |
