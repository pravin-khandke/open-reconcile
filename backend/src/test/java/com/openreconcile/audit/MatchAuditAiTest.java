package com.openreconcile.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.ai.AiAvailability;
import com.openreconcile.ai.AiCallException;
import com.openreconcile.audit.ai.AiMatchAuditor;
import com.openreconcile.matching.MatchCase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class MatchAuditAiTest extends AuditTestBase {
    @MockitoBean AiMatchAuditor aiAuditor;
}
