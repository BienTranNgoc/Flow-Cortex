package com.flowcortex.billing.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.history.AgreementReader.Agreement;
import com.flowcortex.billing.history.AgreementReader.Page;
import com.flowcortex.billing.terms.AcceptedTermsReader;
import com.flowcortex.billing.terms.AcceptedTermsReader.AcceptedTerms;
import com.flowcortex.billing.terms.AcceptedTermsReader.Provenance;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import tools.jackson.databind.ObjectMapper;

class AgreementReaderTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID USER = UUID.randomUUID();
    private static final UUID TX = UUID.randomUUID();
    private static final UUID REV = UUID.randomUUID();

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final AcceptedTermsReader terms = mock(AcceptedTermsReader.class);
    private final AgreementReader reader = new AgreementReader(jdbc, terms);
    private final ObjectMapper mapper = new ObjectMapper();

    private static ResultSet storedRs(boolean withSucceededAt) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(TX);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getTimestamp("succeeded_at")).thenReturn(withSucceededAt ? Timestamp.from(NOW) : null);
        when(rs.getLong("amount_vnd")).thenReturn(199_000L);
        when(rs.getString("currency")).thenReturn("VND");
        when(rs.getString("kind")).thenReturn("plan_purchase");
        when(rs.getString("status")).thenReturn("succeeded");
        when(rs.getString("description")).thenReturn("Pro");
        when(rs.getObject("terms_revision_id", UUID.class)).thenReturn(REV);
        return rs;
    }

    @SuppressWarnings("unchecked")
    @Test
    void pageAndFindMapPurchasesAndTerms() throws Exception {
        ResultSet rs = storedRs(true);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(rs, 0)));
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn(1L, (Long) null);
        Provenance prov = new Provenance("pinned", AcceptedTermsReader.SLUG, REV, NOW);
        when(terms.provenanceOf(any())).thenReturn(Map.of(TX, prov));

        Page p1 = reader.page(USER, HistoryQuery.parse("0", "20", null));
        assertThat(p1.rows()).hasSize(1);
        assertThat(p1.total()).isEqualTo(1L);
        assertThat(p1.rows().getFirst().terms()).isEqualTo(prov);

        Page p2 = reader.page(USER, HistoryQuery.parse("0", "20", null));
        assertThat(p2.total()).isZero();

        ResultSet unpaidRs = storedRs(false);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(unpaidRs, 0)));
        AcceptedTerms accepted = new AcceptedTerms(prov, mapper.readTree("[]"), mapper.readTree("{}"));
        when(terms.resolve(REV, NOW)).thenReturn(accepted);

        Optional<Agreement> found = reader.find(USER, TX);
        assertThat(found).isPresent();
        assertThat(found.get().purchase().collectedAt()).isNull();
        assertThat(found.get().terms()).isEqualTo(prov);
    }
}
