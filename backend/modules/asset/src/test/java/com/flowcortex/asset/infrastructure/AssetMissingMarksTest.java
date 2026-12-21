package com.flowcortex.asset.infrastructure;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class AssetMissingMarksTest {

    @Test
    void markGoneAndClearExecuteUpdates() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AssetMissingMarks marks = new AssetMissingMarks(jdbc);
        UUID id = UUID.randomUUID();
        UUID spaceId = UUID.randomUUID();

        marks.markGone(id, spaceId);
        marks.clear(id, spaceId);

        verify(jdbc).update(contains("COALESCE(missing_at, now())"), any(MapSqlParameterSource.class));
        verify(jdbc).update(contains("missing_at = NULL"), any(MapSqlParameterSource.class));
    }
}
