package com.flowcortex.asset.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.infrastructure.RunResultQueries.RunResultRow;
import com.flowcortex.asset.infrastructure.RunResultQueries.ThumbnailRow;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class RunResultQueriesTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final RunResultQueries queries = new RunResultQueries(jdbc);
    private final UUID spaceId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();

    @Test
    void resultsShortCircuitsEmptyInput() {
        assertThat(queries.results(spaceId, ownerId, List.of())).isEmpty();
        verifyNoInteractions(jdbc);
    }

    @Test
    void resultsGroupsThumbnailsPerRunAndHandlesNullArrayAndNullThumbnail() throws SQLException {
        UUID run1 = UUID.randomUUID();
        UUID run2 = UUID.randomUUID();
        UUID thumb1 = UUID.randomUUID();
        UUID thumb2 = UUID.randomUUID();

        Array kindsArray = mock(Array.class);
        when(kindsArray.getArray()).thenReturn(new String[] {"image", "video"});

        ResultSet rs1 = mock(ResultSet.class);
        when(rs1.getObject("run_id", UUID.class)).thenReturn(run1);
        when(rs1.getLong("asset_count")).thenReturn(2L);
        when(rs1.getArray("kinds")).thenReturn(kindsArray);
        when(rs1.getString("registration_status")).thenReturn("done");
        when(rs1.getObject("thumb_id", UUID.class)).thenReturn(thumb1);
        when(rs1.getString("thumb_title")).thenReturn("Frame 1");
        when(rs1.getString("thumb_mime")).thenReturn("image/png");
        when(rs1.getString("thumb_bucket")).thenReturn("media");
        when(rs1.getString("thumb_key")).thenReturn("k/1.png");

        ResultSet rs2 = mock(ResultSet.class);
        when(rs2.getObject("run_id", UUID.class)).thenReturn(run1);
        when(rs2.getObject("thumb_id", UUID.class)).thenReturn(thumb2);
        when(rs2.getString("thumb_title")).thenReturn("Frame 2");
        when(rs2.getString("thumb_mime")).thenReturn("image/jpeg");
        when(rs2.getString("thumb_bucket")).thenReturn("media");
        when(rs2.getString("thumb_key")).thenReturn("k/2.jpg");

        ResultSet rs3 = mock(ResultSet.class);
        when(rs3.getObject("run_id", UUID.class)).thenReturn(run2);
        when(rs3.getLong("asset_count")).thenReturn(0L);
        when(rs3.getArray("kinds")).thenReturn(null);
        when(rs3.getString("registration_status")).thenReturn(null);
        when(rs3.getObject("thumb_id", UUID.class)).thenReturn(null);

        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            handler.processRow(rs1);
            handler.processRow(rs2);
            handler.processRow(rs3);
            return null;
        }).when(jdbc).query(anyString(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));

        List<RunResultRow> rows = queries.results(spaceId, ownerId, List.of(run1, run2));

        assertThat(rows).containsExactly(
                new RunResultRow(run1, 2L, List.of("image", "video"), List.of(
                        new ThumbnailRow(thumb1, "Frame 1", "image/png", "media", "k/1.png"),
                        new ThumbnailRow(thumb2, "Frame 2", "image/jpeg", "media", "k/2.jpg")), "done"),
                new RunResultRow(run2, 0L, List.of(), List.of(), null));
    }
}
