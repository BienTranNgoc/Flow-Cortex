package com.flowcortex.user.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedStatusException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;

class AuditReadRecorderTest {

    private static final UUID ACTOR = UUID.randomUUID();

    private final JdbcAdminAuditWriter writer = mock(JdbcAdminAuditWriter.class);
    private final AdminAuditActorReader actorReader = mock(AdminAuditActorReader.class);
    private final AuditReadRecorder recorder = new AuditReadRecorder(writer, actorReader);

    @Test
    void recordsSuccessEntryWithTruncatedUserAgent() {
        when(actorReader.read(ACTOR)).thenReturn(new ActorSnapshot("admin@x.io", "Ada"));

        recorder.recordOrRefuse(ACTOR, "user.export", "user", null, null, null, "10.0.0.1", "a".repeat(600));

        ArgumentCaptor<AdminAuditEntry> captor = ArgumentCaptor.forClass(AdminAuditEntry.class);
        verify(writer).writeOrThrow(captor.capture());
        assertThat(captor.getValue().status()).isEqualTo(AdminAuditEntry.Status.SUCCESS);
        assertThat(captor.getValue().userAgent()).hasSize(AdminAuditInterceptor.MAX_USER_AGENT_LENGTH);

        recorder.recordOrRefuse(ACTOR, "user.export", "user", null, null, null, "10.0.0.1", null);
        verify(writer, org.mockito.Mockito.times(2)).writeOrThrow(any());
    }

    @Test
    void refusesWithServiceUnavailableWhenWriteFails() {
        when(actorReader.read(ACTOR)).thenReturn(ActorSnapshot.UNKNOWN);
        doThrow(new DataAccessResourceFailureException("db down")).when(writer).writeOrThrow(any());

        assertThatThrownBy(() -> recorder.recordOrRefuse(
                ACTOR, "user.export", "user", null, null, null, "10.0.0.1", "ua"))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
}
