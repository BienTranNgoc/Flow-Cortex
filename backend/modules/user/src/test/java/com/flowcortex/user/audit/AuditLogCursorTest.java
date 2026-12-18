package com.flowcortex.user.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuditLogCursorTest {

    @Test
    void roundTripsInstantToMicrosecondPrecisionAndUuid() {
        Instant at = Instant.parse("2026-11-15T12:34:56.123456Z");
        UUID id = UUID.randomUUID();
        AuditLogCursor cursor = new AuditLogCursor(at, id);

        AuditLogCursor decoded = AuditLogCursor.decode(cursor.encode());

        assertThat(decoded).isEqualTo(cursor);
    }

    @Test
    void rejectsOversizedNonBase64AndMalformedCursors() {
        assertThatThrownBy(() -> AuditLogCursor.decode("a".repeat(121)))
                .isInstanceOf(AuditLogFilter.Invalid.class);
        assertThatThrownBy(() -> AuditLogCursor.decode("not*base64"))
                .isInstanceOf(AuditLogFilter.Invalid.class);

        String badPayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("bad-payload".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> AuditLogCursor.decode(badPayload))
                .isInstanceOf(AuditLogFilter.Invalid.class);
    }
}
