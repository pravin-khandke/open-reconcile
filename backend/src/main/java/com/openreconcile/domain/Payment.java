package com.openreconcile.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "payment")
public class Payment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PaymentSource source;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "date", nullable = false)
    private LocalDate date;

    /** For ACH payments this holds the NACHA trace number. */
    private String reference;

    private String utr;

    @Column(name = "cheque_no")
    private String chequeNo;

    @Column(columnDefinition = "text")
    private String narration;

    private String payer;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PaymentStatus status = PaymentStatus.NEW;

    @Column(name = "return_entry", nullable = false)
    private boolean returnEntry = false;

    /** False for returns, reversals and debits: they are never proposed for matching. */
    @Column(nullable = false)
    private boolean proposable = true;

    @Column(name = "import_file_id")
    private Long importFileId;

    protected Payment() {}

    public Payment(PaymentSource source, BigDecimal amount, String currency, LocalDate date) {
        this.source = source;
        this.amount = amount;
        this.currency = currency;
        this.date = date;
    }

    public Long getId() { return id; }
    public PaymentSource getSource() { return source; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public LocalDate getDate() { return date; }
    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }
    public String getUtr() { return utr; }
    public void setUtr(String utr) { this.utr = utr; }
    public String getChequeNo() { return chequeNo; }
    public void setChequeNo(String chequeNo) { this.chequeNo = chequeNo; }
    public String getNarration() { return narration; }
    public void setNarration(String narration) { this.narration = narration; }
    public String getPayer() { return payer; }
    public void setPayer(String payer) { this.payer = payer; }
    public PaymentStatus getStatus() { return status; }
    public void setStatus(PaymentStatus status) { this.status = status; }
    public boolean isReturnEntry() { return returnEntry; }
    public void setReturnEntry(boolean returnEntry) { this.returnEntry = returnEntry; }
    public boolean isProposable() { return proposable; }
    public void setProposable(boolean proposable) { this.proposable = proposable; }
    public Long getImportFileId() { return importFileId; }
    public void setImportFileId(Long importFileId) { this.importFileId = importFileId; }
}
