package com.flowcortex.billing.tax;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class VatRatePublisherTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID ACTOR = UUID.randomUUID();
    private static final UUID OPEN_ID = UUID.randomUUID();
    private static final UUID CREATED_ID = UUID.randomUUID();
    private static final PublishVatRate CMD = new PublishVatRate("VN", "it_services", 800, "  Decree 2026  ");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final VatRates rates = mock(VatRates.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final VatRatePublisher publisher = new VatRatePublisher(jdbc, rates, clock);

    @SuppressWarnings("unchecked")
    private void stubPrecedent(UUID id, int rateBps) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getInt("rate_bps")).thenReturn(rateBps);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<?> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });
    }

    @Test
    void publishHappyPathAndBlankNote() throws Exception {
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(OPEN_ID));
        stubPrecedent(OPEN_ID, 1000);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Boolean.class)))
                .thenReturn(false);
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(0, 1);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(CREATED_ID);
        VatRateEntry entry = new VatRateEntry(CREATED_ID, 800, LocalDate.of(2026, 12, 10), null, "Decree 2026");
        when(rates.timeline("VN", "it_services")).thenReturn(List.of(entry));

        PublishedVatRate res = publisher.publish(CMD, ACTOR);
        assertThat(res.publishedRateId()).isEqualTo(CREATED_ID);
        assertThat(res.rates()).containsExactly(entry);

        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(0, 1);
        publisher.publish(new PublishVatRate("VN", "it_services", 800, "   "), ACTOR, NOW);
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(0, 1);
        publisher.publish(new PublishVatRate("VN", "it_services", 800, null), ACTOR, NOW);
    }

    @Test
    void publishRefusesInvalidTimelineStatesAndConflicts() throws Exception {
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of());
        assertThatThrownBy(() -> publisher.publish(CMD, ACTOR, NOW))
                .isInstanceOf(VatRateConflictException.class)
                .extracting("code").isEqualTo(VatRateConflictException.NO_OPEN_ROW);

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(OPEN_ID, CREATED_ID));
        assertThatThrownBy(() -> publisher.publish(CMD, ACTOR, NOW))
                .isInstanceOf(VatRateConflictException.class)
                .extracting("code").isEqualTo(VatRateConflictException.MULTIPLE_OPEN_ROWS);

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(OPEN_ID));
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
        assertThatThrownBy(() -> publisher.publish(CMD, ACTOR, NOW))
                .isInstanceOf(VatRateConflictException.class)
                .extracting("code").isEqualTo(VatRateConflictException.NO_PRECEDENT);

        stubPrecedent(OPEN_ID, 1000);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Boolean.class)))
                .thenReturn(true);
        assertThatThrownBy(() -> publisher.publish(CMD, ACTOR, NOW))
                .isInstanceOf(VatRateConflictException.class)
                .extracting("code").isEqualTo(VatRateConflictException.IN_USE);

        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Boolean.class)))
                .thenReturn(false);
        when(jdbc.update(anyString(), any(SqlParameterSource.class)))
                .thenThrow(new DataIntegrityViolationException("fk"));
        assertThatThrownBy(() -> publisher.publish(CMD, ACTOR, NOW))
                .isInstanceOf(VatRateConflictException.class)
                .extracting("code").isEqualTo(VatRateConflictException.IN_USE);

        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(0, 0);
        assertThatThrownBy(() -> publisher.publish(CMD, ACTOR, NOW))
                .isInstanceOf(IllegalStateException.class);
    }
}
