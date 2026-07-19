package com.openreconcile.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.matching.MatchCase;
import com.openreconcile.review.ReviewException;
import com.openreconcile.review.ReviewModels.LinkRequest;
import com.openreconcile.review.ReviewModels.UnmatchedRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MatchHistoryFlowTest extends AuditTestBase {

    private List<Map<String, Object>> rows() {
        return jdbc.queryForList("SELECT id, proposal_id, event, match_case, source, actor, total_payment, total_allocated,"
                + " currency FROM match_history ORDER BY id");
    }
}
