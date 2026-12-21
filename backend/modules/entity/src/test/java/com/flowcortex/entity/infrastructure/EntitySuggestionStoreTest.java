package com.flowcortex.entity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.entity.domain.LabelSuggestions.LabelUse;
import com.flowcortex.entity.infrastructure.EntitySuggestionStore.Counted;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class EntitySuggestionStoreTest {

    private static final Instant NOW = Instant.parse("2026-11-20T08:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final EntitySuggestionStore store = new EntitySuggestionStore(jdbc);
    private final UUID spaceId = UUID.randomUUID();

    @Test
    @SuppressWarnings("unchecked")
    void tagsAndCategoriesWorkWithAndWithoutQueryPrefix() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("label")).thenReturn("Sale");
        when(rs.getLong("uses")).thenReturn(4L);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<Counted>) inv.getArgument(2)).mapRow(rs, 0)));

        assertThat(store.tags(spaceId, null, 10)).containsExactly(new Counted("Sale", 4L));
        assertThat(store.tags(spaceId, "sa", 10)).containsExactly(new Counted("Sale", 4L));
        assertThat(store.categories(spaceId, null, 20)).containsExactly(new Counted("Sale", 4L));
        assertThat(store.categories(spaceId, "sa", 20)).containsExactly(new Counted("Sale", 4L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void labelUsesMapsRows() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("label")).thenReturn("Front");
        when(rs.getString("label_key")).thenReturn("front");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<LabelUse>) inv.getArgument(2)).mapRow(rs, 0)));

        assertThat(store.labelUses(spaceId, "logo")).containsExactly(new LabelUse("Front", "front", NOW));
        assertThat(store.labelUses(spaceId, null)).containsExactly(new LabelUse("Front", "front", NOW));
    }
}
