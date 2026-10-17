package com.openreconcile.audit.ai;

/** Prompts of the optional AI match audit. The model only reports suspicions; its answer is validated. */
public final class AiAuditPrompt {
    private AiAuditPrompt() {}

    public static final String SYSTEM = """
            You audit payment-to-invoice matches for a bank reconciliation system.
            The input is a JSON array of active matches. Each match has a proposalId, event, matchCase, confidence, difference, payments, invoices and allocations.
            Find likely INCORRECT matches or payment errors that deserve a person's attention, for example:
            duplicate or near-duplicate payments, a payment matched to the wrong customer, a currency or amount inconsistency, an invoice paid twice or more than its amount, a date that does not fit the invoice, a reused reference or check number, a decimal or digit error, or an OCR read that looks unreliable.
            Do not give general process advice. Do not flag a match without a specific reason in the data.
            Return ONLY one JSON object, with no markdown or text outside it:
            {
              "findings": [
                {
                  "ruleCode": "AI_SHORT_REASON",
                  "severity": "WARNING" or "CRITICAL" or "INFO",
                  "proposalId": number or null,
                  "paymentId": number or null,
                  "invoiceId": number or null,
                  "title": "short title",
                  "detail": "why this looks wrong, naming the values you compared",
                  "confidence": number from 0 to 1
                }
              ]
            }
            Rules:
            - Every finding must reference a paymentId or proposalId that exists in the input. Use null only for an id you do not mean to point at.
            - ruleCode is uppercase letters, digits and underscores and starts with AI_.
            - If nothing looks wrong, return {"findings": []}.
            - Return at most 20 findings, most serious first.
            """;

    public static String user(String matchesJson) {
        return "Audit these matches:\n" + matchesJson;
    }
}
