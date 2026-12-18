package com.flowcortex.user.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.servlet.LocaleResolver;
import tools.jackson.databind.json.JsonMapper;

class AuditLogControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-15T12:30:00Z");
    private static final UUID ACTOR = UUID.randomUUID();
    private static final UUID ROW_ID = UUID.randomUUID();

    private final AuditLogRepository repository = mock(AuditLogRepository.class);
    private final AuditLogExportService exportService = mock(AuditLogExportService.class);
    private final AuditFacets facets = mock(AuditFacets.class);
    private final MessageSource messages = mock(MessageSource.class);
    private final LocaleResolver localeResolver = mock(LocaleResolver.class);
    private final AuditLogController controller = new AuditLogController(
            repository, exportService, facets, messages, localeResolver, Clock.fixed(NOW, ZoneOffset.UTC));

    private static AuditLogRepository.Row row(UUID id, Instant at) {
        return new AuditLogRepository.Row(
                id, at, ACTOR, "admin@x.io", "Ada", "user.role.change", "user", "u-1", "secret@x.io",
                JsonMapper.builder().build().createObjectNode(), "success", null, "10.0.0.1", "ua", "http");
    }

    @Test
    void listReturnsPageAndNextCursorWhenMoreRowsExist() {
        AuditLogRepository.Row r1 = row(ROW_ID, NOW);
        AuditLogRepository.Row r2 = row(UUID.randomUUID(), NOW.minusSeconds(1));
        when(repository.page(any(), eq(null), eq(2))).thenReturn(List.of(r1, r2));

        AuditLogController.AuditLogPage page = controller.list(
                null, null, null, null, null, null, null, null, null, 1);

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).id()).isEqualTo(ROW_ID);
        assertThat(page.nextCursor()).isEqualTo(new AuditLogCursor(NOW, ROW_ID).encode());

        AuditLogCursor cursor = new AuditLogCursor(NOW, ROW_ID);
        when(repository.page(any(), eq(cursor), eq(51))).thenReturn(List.of(r1));
        AuditLogController.AuditLogPage lastPage = controller.list(
                null, null, null, null, null, null, null, null, cursor.encode(), 50);
        assertThat(lastPage.nextCursor()).isNull();
    }

    @Test
    void facetsDelegatesToAuditFacets() {
        when(facets.actions()).thenReturn(List.of("a.b"));
        when(facets.resourceTypes()).thenReturn(List.of("a"));

        AuditLogController.AuditLogFacets res = controller.facets();

        assertThat(res.actions()).containsExactly("a.b");
        assertThat(res.resourceTypes()).containsExactly("a");
    }

    @Test
    void exportReturnsCsvAttachment() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(ACTOR.toString()).build();
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("10.0.0.1");
        req.addHeader(HttpHeaders.USER_AGENT, "Mozilla");
        byte[] csv = "data".getBytes(StandardCharsets.UTF_8);
        when(exportService.export(eq(ACTOR), any(), eq("10.0.0.1"), eq("Mozilla"))).thenReturn(csv);

        ResponseEntity<byte[]> response = controller.export(
                jwt, req, null, null, null, null, null, null, null, null);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getContentType().toString()).isEqualTo("text/csv;charset=UTF-8");
        assertThat(response.getHeaders().getContentDisposition().getFilename())
                .isEqualTo("audit-log-20261115-1230.csv");
        assertThat(response.getBody()).isEqualTo(csv);
    }

    @Test
    void invalidParametersFormatsValidationProblem() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        when(localeResolver.resolveLocale(req)).thenReturn(Locale.ENGLISH);
        when(messages.getMessage("problem.validationFailed", null, Locale.ENGLISH)).thenReturn("Invalid");
        when(messages.getMessage("audit.filter.cursor", null, Locale.ENGLISH)).thenReturn("Bad cursor");

        ProblemDetail detail = controller.invalidParameters(
                new AuditLogFilter.Invalid(Map.of("cursor", "audit.filter.cursor")), req);

        assertThat(detail.getStatus()).isEqualTo(400);
        assertThat(detail.getDetail()).isEqualTo("Invalid");
        assertThat(detail.getProperties().get("errors")).isEqualTo(Map.of("cursor", "Bad cursor"));
    }
}
