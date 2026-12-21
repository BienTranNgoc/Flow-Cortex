package com.flowcortex.support.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.StoredAttachment;
import com.flowcortex.support.request.RetentionRepository.ClosedRequest;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class RetentionRepositoryTest {

    private static final Instant CUTOFF = Instant.parse("2025-10-20T00:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final RetentionRepository repository = new RetentionRepository(jdbc);

    @Test
    @SuppressWarnings("unchecked")
    void lockClosedBeforeMapsClosedRequests() throws Exception {
        UUID id = UUID.randomUUID();
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getLong("number")).thenReturn(77L);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<ClosedRequest>) inv.getArgument(2)).mapRow(rs, 0)));

        assertThat(repository.lockClosedBefore(CUTOFF, 200)).containsExactly(new ClosedRequest(id, 77L));
    }

    @Test
    void attachmentsOfHandlesEmptyAndGroupsByRequest() throws Exception {
        assertThat(repository.attachmentsOf(List.of())).isEmpty();
        verifyNoInteractions(jdbc);

        UUID req = UUID.randomUUID();
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("request_id", UUID.class)).thenReturn(req);
        when(rs.getString("bucket")).thenReturn("media");
        when(rs.getString("object_key")).thenReturn("k1", "k2");
        when(rs.getString("content_type")).thenReturn("image/png");
        when(rs.getLong("size_bytes")).thenReturn(128L, 256L);
        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            handler.processRow(rs);
            handler.processRow(rs);
            return null;
        }).when(jdbc).query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));

        Map<UUID, List<StoredAttachment>> result = repository.attachmentsOf(List.of(req));

        assertThat(result).containsKey(req);
        assertThat(result.get(req)).containsExactly(
                new StoredAttachment("media", "k1", "image/png", 128L),
                new StoredAttachment("media", "k2", "image/png", 256L));
    }

    @Test
    void deleteRequestsHandlesEmptyAndNonEmpty() {
        assertThat(repository.deleteRequests(List.of())).isZero();
        verifyNoInteractions(jdbc);

        UUID req = UUID.randomUUID();
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1);

        assertThat(repository.deleteRequests(List.of(req))).isEqualTo(1);
    }
}
