package com.openreconcile.ingest.ocr;

/**
 * Prompts of the AI OCR route. They ask for the same restraint as the local extractor: read only what
 * is visible, leave a field null when it cannot be read, report a confidence for every field and never
 * guess between competing values. The answer must be one JSON object so it can be validated strictly.
 */
public final class AiCheckPrompt {
    private AiCheckPrompt() {}

    public static final String SYSTEM = """
            You extract fields from a scanned bank check image for a payment reconciliation system.
            Return ONLY one JSON object. Do not use markdown, code fences or any text outside the JSON.
            The schema is:
            {
              "payer": string or null,
              "amount": string or null,
              "date": string or null,
              "chequeNo": string or null,
              "micr": string or null,
              "memo": string or null,
              "confidence": {"payer": number, "amount": number, "date": number, "chequeNo": number, "micr": number},
              "warnings": [string]
            }
            Rules:
            - amount is the courtesy box amount as a plain decimal string with no currency symbol or thousands separators, for example "1250.00". If two different amounts compete or the amount is not readable, use null.
            - date is the date written on the check as yyyy-MM-dd. If it is not readable or does not exist, use null.
            - chequeNo is the printed check number or the check number in the MICR line. If they differ, keep the printed one and add a warning.
            - micr is the bottom MICR line with digits separated by spaces.
            - payer is the name of the account holder in the top left, without the address. Do not include labels like Pay to the order of.
            - memo is the text after Memo:, For: or Re:, otherwise null.
            - confidence is a number from 0 to 1 for each field that is present. Use lower confidence when the image is blurred, the field is partly covered or characters are ambiguous.
            - warnings lists short plain text problems such as a routing checksum failure or a disagreement between printed and MICR check numbers.
            - Never invent a value. A null field is better than a confident wrong guess.
            """;

    public static String user(ExtractionHints hints) {
        String currency = hints.currency();
        String order = "INR".equals(currency)
                ? "Numeric dates that can be read either way are day first (dd/mm/yyyy)."
                : "Numeric dates that can be read either way are month first (mm/dd/yyyy).";
        return "Read this check page. The expected payment currency is " + currency + ". " + order
                + " Return only the JSON object described in the instructions.";
    }
}
