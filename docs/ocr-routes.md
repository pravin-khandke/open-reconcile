# OCR routes

## Two routes, one setting

Scanned check pages are read by one of two routes. The admin setting `OCR_ENGINE` selects the route for each imported file. The default is `TESSERACT`.

| Value | Engine | Where it runs | Cost |
| --- | --- | --- | --- |
| `TESSERACT` | Built in Tesseract 5 through tess4j, with the existing word extraction and `CheckExtractor` rules | On the application server | None per page |
| `AI` | Spring AI `ChatClient` with the OpenAI compatible chat starter and a vision model | At the configured provider | Per request, at the provider's price |

The local route gives a team a cost effective way to run check OCR without a per page AI service cost. The operator can switch the flag to `AI` for the work where it fits, for example unusual layouts or noisy scans, and switch back at any time. Switching needs no restart.

## What is the same

- Both routes return `CheckFields` (payer, amount, date, check number, MICR line, confidence per field, low confidence fields and warnings) and the memo text.
- Both write the same payment attributes: `ocr.engine` (`TESSERACT` or `AI`), `ocr.page`, `ocr.confidence.<field>`, `ocr.low.<field>`, `ocr.micr` and `ocr.manual_entry` when the amount or date is missing.
- A page where amount or date cannot be read becomes a payment that needs manual entry. It is never guessed.
- Both go through human review and the same approval checks. Neither can approve a payment.
- Limits on images, PDF pages, encrypted PDFs and embedded oversized images apply before the route is selected.

## AI route configuration

Environment variables for the backend (also mapped in `docker-compose.yml`):

| Variable | Default | Meaning |
| --- | --- | --- |
| `AI_API_KEY` | unset | Key for the provider. The AI route and AI audit are unavailable without it |
| `AI_BASE_URL` | `https://api.openai.com` | OpenAI compatible base URL, for example a local server |
| `AI_MODEL` | `gpt-4o-mini` | Vision model name |
| `AI_TIMEOUT` | `60s` | Request timeout |
| `AI_MAX_RETRIES` | `1` | Retries on a failed request |

The key is read from the environment only. It is never stored in the settings table, returned by the API or written to a log. Spring AI starts with a placeholder key when `AI_API_KEY` is unset so the application boots, and `AiAvailability` reports the route as not configured.

## AI request and answer

`AiCheckPrompt` asks the model to return one JSON object with payer, amount, date, chequeNo, micr, memo, confidence and warnings. `AiCheckEngine` renders the page image to PNG and sends it with the prompt through `SpringAiGateway`. `AiCheckParser` treats the answer as untrusted text:

- markdown fences and text around the JSON object are removed
- amount must be a positive decimal with at most 12 integer digits. Currency symbols and thousands separators are cleaned, more than 4 decimals is rounded half up
- date must be `yyyy-MM-dd` and a real date
- check number must be digits and MICR must look like a MICR line
- wrong types, invalid dates, non-positive amounts and unknown shapes become missing fields with a warning
- confidence is clamped to 0..1. A present field without confidence gets 0.5 and a warning so it is flagged for review
- model warnings are cleaned, de-duplicated and capped

If no JSON object can be found, or the model call fails, the page is treated as unreadable and waits for manual entry. If the route itself is unavailable before the file starts, the import fails with `OCR engine not available: <reason>`.

## Status endpoint

`GET /api/admin/ocr/status` returns the selected route, whether Tesseract is ready and why not, and whether the AI route is configured, its reason and model name. The endpoint is for admins only and includes no key.

## Choosing a route

- Keep `TESSERACT` for normal volume where local processing and no per page fee matter most.
- Use `AI` when accuracy on difficult scans is worth the per request cost, or when the provider is a local OpenAI compatible server.
- Both routes keep the original page image until the retention period ends, so a reviewer can always compare flagged fields with the image.
