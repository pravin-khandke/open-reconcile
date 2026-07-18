package com.openreconcile.audit;

import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.admin.AuditService;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.matching.MatchCase;
import com.openreconcile.matching.MatchProposal;
import com.openreconcile.matching.MatchProposal.ProposedAllocation;
import com.openreconcile.matching.ProposalStore;
import com.openreconcile.review.ReviewModels.ApproveRequest;
import com.openreconcile.review.ReviewService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Empties match history and audit tables and offers builders for payments, invoices and proposals. */
@SpringBootTest
abstract class AuditTestBase extends AbstractPostgresTest {
    static final LocalDate DAY = LocalDate.of(2025, 1, 15);
}
