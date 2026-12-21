package com.flowcortex.support.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.StoredAttachment;
import com.flowcortex.user.api.UserActivityItem;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class SupportRequestComponentsTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    @Test
    @SuppressWarnings("unchecked")
    void activitySourceReturnsSourceAndMapsRows() throws Exception {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        SupportRequestActivitySource source = new SupportRequestActivitySource(jdbc);
        UUID accountId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();

        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(requestId);
        when(rs.getString("id")).thenReturn(requestId.toString());
        when(rs.getLong("number")).thenReturn(42L);
        when(rs.getString("subject")).thenReturn("Cannot top up");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<UserActivityItem>) inv.getArgument(2)).mapRow(rs, 0)));

        assertThat(source.source()).isEqualTo(SupportRequestActivitySource.SOURCE);
        List<UserActivityItem> items = source.page(accountId, null, 20);
        assertThat(items).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(requestId);
            assertThat(item.action()).isEqualTo("support_request.create");
            assertThat(item.objectLabel()).isEqualTo("#42 Cannot top up");
            assertThat(item.occurredAt()).isEqualTo(NOW);
        });
    }

    @Test
    void attachmentsReleaserDelegatesAndRethrowsOnFailure() {
        MediaJobs mediaJobs = mock(MediaJobs.class);
        SupportAttachmentsReleaser releaser = new SupportAttachmentsReleaser(mediaJobs);
        List<StoredAttachment> attachments = List.of(new StoredAttachment("b", "k", "image/png", 10L));
        SupportAttachmentsReleaseRequested event = new SupportAttachmentsReleaseRequested(7L, attachments);

        releaser.on(event);
        verify(mediaJobs).releaseAttachments(attachments);

        doThrow(new IllegalStateException("storage down")).when(mediaJobs).releaseAttachments(attachments);
        assertThatThrownBy(() -> releaser.on(event)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void openRequestDeletionBlockerExposesMetadataAndDelegatesToRepository() {
        RequestRepository requests = mock(RequestRepository.class);
        OpenRequestDeletionBlocker blocker = new OpenRequestDeletionBlocker(requests);
        UUID userId = UUID.randomUUID();
        when(requests.existsOpenFor(userId)).thenReturn(true, false);

        assertThat(blocker.key()).isEqualTo("support.open_request");
        assertThat(blocker.defaultSortOrder()).isEqualTo(1);
        assertThat(blocker.defaultMessageVi()).isNotBlank();
        assertThat(blocker.defaultMessageEn()).isNotBlank();
        assertThat(blocker.blocks(userId)).isTrue();
        assertThat(blocker.blocks(userId)).isFalse();
    }
}
