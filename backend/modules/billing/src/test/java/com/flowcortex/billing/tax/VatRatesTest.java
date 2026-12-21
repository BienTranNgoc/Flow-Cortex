package com.flowcortex.billing.tax;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

public class VatRatesTest {

    public static VatRateUnavailableException unavailable(String jurisdiction, String category, LocalDate day) {
        return new VatRateUnavailableException(jurisdiction, category, day);
    }

    public static VatRateAmbiguousException ambiguous(String jurisdiction, String category, LocalDate day) {
        return new VatRateAmbiguousException(jurisdiction, category, day);
    }

    private static final Instant AT = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID RATE_ID = UUID.randomUUID();

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final VatRates rates = new VatRates(jdbc, new VatTelemetry(meters));

    @SuppressWarnings("unchecked")
    @Test
    void resolveSplitAtAndTimelineCoverAllOutcomes() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(RATE_ID);
        when(rs.getInt("rate_bps")).thenReturn(800);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<?> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(rs, 0));
                });

        StoredSplit split = rates.splitAt(108_000L, AT);
        assertThat(split.baseVnd()).isEqualTo(100_000L);
        assertThat(split.taxVnd()).isEqualTo(8_000L);
        assertThat(split.rateBps()).isEqualTo(800);
        assertThat(split.rateId()).isEqualTo(RATE_ID);
        assertThat(meters.counter("billing.vat.rate.lookup", "outcome", "resolved").count()).isEqualTo(1.0);

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
        assertThatThrownBy(() -> rates.resolve(AT))
                .isInstanceOf(VatRateUnavailableException.class)
                .satisfies(e -> {
                    VatRateUnavailableException ex = (VatRateUnavailableException) e;
                    assertThat(ex.jurisdiction()).isEqualTo("VN");
                    assertThat(ex.category()).isEqualTo("it_services");
                    assertThat(ex.day()).isEqualTo(VatDay.of(AT));
                });
        assertThat(meters.counter("billing.vat.rate.lookup", "outcome", "missing").count()).isEqualTo(1.0);

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(new ResolvedRate(RATE_ID, 800), new ResolvedRate(UUID.randomUUID(), 1000)));
        assertThatThrownBy(() -> rates.resolve(AT))
                .isInstanceOf(VatRateAmbiguousException.class)
                .satisfies(e -> {
                    VatRateAmbiguousException ex = (VatRateAmbiguousException) e;
                    assertThat(ex.jurisdiction()).isEqualTo("VN");
                    assertThat(ex.category()).isEqualTo("it_services");
                    assertThat(ex.day()).isEqualTo(VatDay.of(AT));
                });
        assertThat(meters.counter("billing.vat.rate.lookup", "outcome", "ambiguous").count()).isEqualTo(1.0);

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenThrow(new RuntimeException("db down"));
        assertThatThrownBy(() -> rates.resolve(AT)).hasMessage("db down");
        assertThat(meters.counter("billing.vat.rate.lookup", "outcome", "failed").count()).isEqualTo(1.0);

        ResultSet timelineRs = mock(ResultSet.class);
        LocalDate from = LocalDate.of(2026, 1, 1);
        when(timelineRs.getObject("id", UUID.class)).thenReturn(RATE_ID);
        when(timelineRs.getInt("rate_bps")).thenReturn(800);
        when(timelineRs.getObject("valid_from", LocalDate.class)).thenReturn(from);
        when(timelineRs.getObject("valid_to", LocalDate.class)).thenReturn(null);
        when(timelineRs.getString("source_note")).thenReturn("decree");
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<?> mapper = inv.getArgument(2);
                    return List.of(mapper.mapRow(timelineRs, 0));
                });
        List<VatRateEntry> timeline = rates.timeline("VN", "it_services");
        assertThat(timeline).hasSize(1);
        assertThat(timeline.getFirst().validFrom()).isEqualTo(from);
        assertThat(VatDay.startOf(from)).isNotNull();
    }
}
