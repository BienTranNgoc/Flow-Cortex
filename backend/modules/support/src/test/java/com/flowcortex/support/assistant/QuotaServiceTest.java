package com.flowcortex.support.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.support.assistant.QuotaService.Charge;
import com.flowcortex.support.assistant.QuotaService.Remaining;
import com.flowcortex.support.config.SupportSettingKeys;
import com.flowcortex.support.web.SupportProblemException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class QuotaServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-20T05:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 20);

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final Settings settings = mock(Settings.class);
    private final QuotaService service = new QuotaService(jdbcTemplate, txManager, settings,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp() {
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        when(settings.get(SupportSettingKeys.DAILY_CEILING)).thenReturn(read(2000));
        when(settings.get(SupportSettingKeys.MEMBER_DAILY_QUOTA)).thenReturn(read(50));
        when(settings.get(SupportSettingKeys.GUEST_DAILY_QUOTA)).thenReturn(read(10));
        when(settings.get(SupportSettingKeys.GUEST_NETWORK_DAILY_QUOTA)).thenReturn(read(100));
    }

    @Test
    void chargeMemberIncrementsGlobalAndMemberKeys() {
        Asker.Member member = new Asker.Member(UUID.randomUUID());
        when(jdbcTemplate.queryForList(anyString(), eq(Integer.class), eq(QuotaService.GLOBAL), eq(TODAY), eq(2000)))
                .thenReturn(List.of(1));
        when(jdbcTemplate.queryForList(anyString(), eq(Integer.class), eq(member.subjectKey()), eq(TODAY), eq(50)))
                .thenReturn(List.of(3));

        Charge charge = service.charge(member, 2000);

        assertThat(charge.day()).isEqualTo(TODAY);
        assertThat(charge.keys()).containsExactly(QuotaService.GLOBAL, member.subjectKey());
        assertThat(charge.remaining()).isEqualTo(47);
    }

    @Test
    void chargeGuestAskerOnlySkipsGlobalAndUsesLeastRemaining() {
        Asker.Guest guest = new Asker.Guest("sess", "net");
        when(jdbcTemplate.queryForList(anyString(), eq(Integer.class), eq(guest.subjectKey()), eq(TODAY), eq(10)))
                .thenReturn(List.of(8));
        when(jdbcTemplate.queryForList(anyString(), eq(Integer.class), eq(guest.networkKey()), eq(TODAY), eq(100)))
                .thenReturn(List.of(99));

        Charge charge = service.chargeAskerOnly(guest);

        assertThat(charge.keys()).containsExactly(guest.subjectKey(), guest.networkKey());
        assertThat(charge.remaining()).isEqualTo(1);
    }

    @Test
    void chargeThrowsPausedWhenGlobalCeilingHitAndWarnsOnlyOncePerDay() {
        Asker.Member member = new Asker.Member(UUID.randomUUID());
        when(jdbcTemplate.queryForList(anyString(), eq(Integer.class), eq(QuotaService.GLOBAL), eq(TODAY), eq(2000)))
                .thenReturn(List.of());

        assertThatThrownBy(() -> service.charge(member, 2000))
                .isInstanceOfSatisfying(SupportProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.code()).isEqualTo("assistant-paused");
                    assertThat(e.properties()).containsEntry("retryAt", QuotaService.resetsAt(TODAY));
                });
        assertThatThrownBy(() -> service.charge(member, 2000))
                .isInstanceOf(SupportProblemException.class);
    }

    @Test
    void chargeThrowsExhaustedWhenSubjectQuotaReached() {
        Asker.Member member = new Asker.Member(UUID.randomUUID());
        when(jdbcTemplate.queryForList(anyString(), eq(Integer.class), eq(QuotaService.GLOBAL), eq(TODAY), eq(2000)))
                .thenReturn(List.of(10));
        when(jdbcTemplate.queryForList(anyString(), eq(Integer.class), eq(member.subjectKey()), eq(TODAY), eq(50)))
                .thenReturn(List.of());

        assertThatThrownBy(() -> service.charge(member, 2000))
                .isInstanceOfSatisfying(SupportProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(e.code()).isEqualTo("assistant-quota");
                });
    }

    @Test
    void refundDecrementsEveryChargedKey() {
        Charge charge = new Charge(TODAY, List.of(QuotaService.GLOBAL, "member:1"), 10);

        service.refund(charge);

        verify(jdbcTemplate, times(2)).update(anyString(), any(), eq(TODAY));
    }

    @Test
    void peekComputesLeastRemainingWithoutCharging() {
        Asker.Guest guest = new Asker.Guest("sess", "net");
        when(jdbcTemplate.queryForList(anyString(), eq(Integer.class), eq(guest.subjectKey()), eq(TODAY)))
                .thenReturn(List.of(12));
        when(jdbcTemplate.queryForList(anyString(), eq(Integer.class), eq(guest.networkKey()), eq(TODAY)))
                .thenReturn(List.of());

        Remaining remaining = service.peek(guest);

        assertThat(remaining.remaining()).isZero();
        assertThat(remaining.resetsAt()).isEqualTo(QuotaService.resetsAt(TODAY));
    }

    @Test
    void ceilingChecksAndRefuseWhenPaused() {
        when(jdbcTemplate.queryForList(anyString(), eq(Integer.class), eq(QuotaService.GLOBAL), eq(TODAY)))
                .thenReturn(List.of(1999), List.of(2000), List.of(1500), List.of(2000));

        assertThat(service.dailyCeiling()).isEqualTo(2000);
        assertThat(service.ceilingReachedToday()).isFalse();
        assertThat(service.ceilingReachedToday()).isTrue();
        assertThat(service.refuseWhenPaused()).isEqualTo(2000);
        assertThatThrownBy(service::refuseWhenPaused)
                .isInstanceOfSatisfying(SupportProblemException.class,
                        e -> assertThat(e.code()).isEqualTo("assistant-paused"));
    }

    private static <T> SettingRead<T> read(T value) {
        return new SettingRead<>(value, value, SettingSource.STORED);
    }
}
