package com.openreconcile.domain;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, Long> {
    /**
     * Payments that could still pair with another one for the same invoice: NEW (so in no proposal yet),
     * proposable, same currency, inside the date range, not the given one. The {@code limit} nearest to
     * {@code center} by date come first (then by id), so a busy window cannot push out the close ones.
     */
    @Query(value = "select p.* from payment p where p.status = 'NEW' and p.proposable and not p.return_entry"
            + " and not p.needs_manual_entry and p.currency = :currency and p.date between :from and :to"
            + " and p.id <> :excludeId and p.amount > 0"
            + " order by abs(p.date - cast(:center as date)), p.id limit :limit", nativeQuery = true)
    List<Payment> findPartnerCandidates(@Param("currency") String currency, @Param("from") LocalDate from,
                                        @Param("to") LocalDate to, @Param("excludeId") Long excludeId,
                                        @Param("center") LocalDate center, @Param("limit") int limit);
}
