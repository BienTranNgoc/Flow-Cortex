package com.flowcortex.chat.quota;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.config.ChatProperties;
import com.flowcortex.chat.quota.QuotaLedger.Subject;
import com.flowcortex.shared.ratelimit.RateLimitDefinition;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class JdbcQuotaLedgerTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final JdbcQuotaLedger ledger = new JdbcQuotaLedger(jdbc, txManager);

    @Test
    void chargeSucceedsWhenAllSubjectsHaveRoomAndRollsBackOnFirstRefusal() {
        SimpleTransactionStatus okStatus = new SimpleTransactionStatus();
        SimpleTransactionStatus failStatus = new SimpleTransactionStatus();
        when(txManager.getTransaction(any())).thenReturn(okStatus, failStatus);

        List<Subject> subjects = List.of(new Subject("member:1", 10), new Subject("global", 100));
        when(jdbc.queryForList(anyString(), eq(Integer.class), eq("member:1"), eq(DAY), eq(10)))
                .thenReturn(List.of(1));
        when(jdbc.queryForList(anyString(), eq(Integer.class), eq("global"), eq(DAY), eq(100)))
                .thenReturn(List.of(1), List.of());

        assertThat(ledger.charge(DAY, subjects)).isEqualTo(OptionalInt.empty());
        assertThat(okStatus.isRollbackOnly()).isFalse();

        assertThat(ledger.charge(DAY, subjects)).isEqualTo(OptionalInt.of(1));
        assertThat(failStatus.isRollbackOnly()).isTrue();
    }

    @Test
    void refundDecrementsEachSubjectKey() {
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        ledger.refund(DAY, List.of("member:1", "global"));

        verify(jdbc).update(anyString(), eq("member:1"), eq(DAY));
        verify(jdbc).update(anyString(), eq("global"), eq(DAY));
    }

    @Test
    void chatRateLimitsBeanCreatesPerMinuteDefinition() {
        ChatProperties props = new ChatProperties(true, "m", new ChatProperties.Quota(100, 5000, 12),
                Duration.ofSeconds(90), Duration.ofSeconds(30), 4, 8, 32, 8192, 1024);

        RateLimitDefinition def = new ChatRateLimits().chatMemberMinuteLimit(props);

        assertThat(def.name()).isEqualTo(ChatRateLimits.MEMBER_MINUTE);
        assertThat(def.capacity()).isEqualTo(12);
        assertThat(def.period()).isEqualTo(Duration.ofMinutes(1));
    }
}
