package com.openreconcile.domain;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, Long> {
    /**
     * Payments that could still pair with another one for the same invoice: NEW (so in no proposal yet),
     * proposable, same currency, inside the date range, not the given one.
     */
    @Query("select p from Payment p where p.status = com.openreconcile.domain.PaymentStatus.NEW"
            + " and p.proposable = true and p.returnEntry = false and p.needsManualEntry = false"
            + " and p.currency = :currency and p.date between :from and :to and p.id <> :excludeId"
            + " and p.amount > 0 order by p.date, p.id")
    List<Payment> findPartnerCandidates(@Param("currency") String currency, @Param("from") LocalDate from,
                                        @Param("to") LocalDate to, @Param("excludeId") Long excludeId,
                                        Pageable page);
}
