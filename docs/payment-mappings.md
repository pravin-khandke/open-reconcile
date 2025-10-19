# Payment mappings: MICR and customer alias

A payment can be identified as a customer before matching looks at names or narration. Two kinds of saved
mapping do that.

- A **payer alias** maps the name printed on a payment (the payer) to a customer. The alias key ignores case,
  punctuation, accents and extra spaces. `ACME  Traders, Pvt. Ltd.` and `acme traders pvt ltd` share a key.
- A **MICR mapping** maps the MICR line read from a scanned check to a customer. For a US check the key is the
  9 digit routing number plus the account number, so the check number is ignored and the next check from the
  same account is identified. An Indian check MICR as read here is the cheque number, the 9 digit bank and
  branch code and a transaction code. The bank and branch code is shared by every customer of that branch, so
  the whole digit sequence is kept. Such a mapping recognises the same check again. Use a payer alias to map
  an Indian customer across checks.

The OCR routes already put the MICR line in the `ocr.micr` attribute. The importer now stores it on
`payment.micr` and the review detail returns it as `micr`.

## When a mapping is saved

The mapping is never guessed. After a reviewer links an invoice by hand on the review screen, the screen asks
whether to remember the payment for the linked invoice's customer. The reviewer chooses the payer alias, the
MICR or both and presses **Save mapping**. **Not now** closes the question without calling the API.

`POST /api/review/payments/{id}/mappings` with `X-Requested-With: XMLHttpRequest` and a JSON body:

```json
{ "customerId": 5, "saveMicr": true, "saveAlias": true }
```

`GET /api/review/mappings` lists saved aliases and MICR mappings with their customer names.

A key belongs to one customer. Saving the same key for the same customer again is a no-op. Saving a key that
is already mapped to another customer is refused with 409 `MAPPING_CONFLICT`. A request that maps both values
rolls back completely when either one conflicts. New mappings write `REVIEW_MAPPING_ALIAS` and
`REVIEW_MAPPING_MICR` audit rows with the payment, customer and key. The API is under `/api/review`, so only
admins and reviewers can call it.

## Automatic matching

During candidate search, a payment whose payer alias or MICR resolves to a customer gets that customer's open
invoices in the date window, with the reasons `CUSTOMER_ALIAS` and `MICR_MAPPING`. When the payer alias and
the MICR point to two different customers the stage is skipped rather than guessing. The customer filter of
the search still applies.

A mapping hit proves the customer, so the scorer does not require the payer name to look like the customer
name. The score starts at `MAPPING_BASE` (0.80) and rises to 1.0 when the amount matches exactly. A mapping
hit ranks above a fuzzy only candidate. The matching job still only proposes a match. A person approves it.
