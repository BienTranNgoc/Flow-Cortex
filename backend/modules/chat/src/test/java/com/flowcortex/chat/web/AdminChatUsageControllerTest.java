package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.turn.TurnUsageReport;
import com.flowcortex.chat.turn.TurnUsageReport.Days;
import com.flowcortex.chat.turn.TurnUsageReport.MemberUsage;
import com.flowcortex.chat.turn.TurnUsageReport.ModelUsage;
import com.flowcortex.chat.turn.TurnUsageReport.Tally;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.user.api.AdminPermissions;
import com.flowcortex.user.api.AdminReadAudit;
import com.flowcortex.user.api.UserDirectory;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.json.JsonMapper;

class AdminChatUsageControllerTest {

    private static final UUID ADMIN = UUID.randomUUID();
    /** 01:30 on the 23rd in Vietnam. */
    private static final Instant NOW = Instant.parse("2026-12-22T18:30:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 23);
    private static final Tally UNPRICED = new Tally(3, 1, 1, 2, 24L, 6L, null);

    private final TurnUsageReport report = mock(TurnUsageReport.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final AdminPermissions permissions = mock(AdminPermissions.class);
    private final AdminReadAudit audit = mock(AdminReadAudit.class);
    private final Jwt jwt = mock(Jwt.class);
    private final AdminChatUsageController controller = new AdminChatUsageController(report,
            new MemberEmails(users, permissions), audit, JsonMapper.builder().build(), Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void anAdmin() {
        when(jwt.getSubject()).thenReturn(ADMIN.toString());
    }

    @Test
    void withoutARangeTheLastThirtyVietnamDaysAreRead() {
        AdminChatUsageController.UsageView view = controller.usage(null, null);

        assertThat(view.from()).isEqualTo(TODAY.minusDays(29));
        assertThat(view.to()).isEqualTo(TODAY);
    }

    @Test
    void aReversedOrTooLongRangeIsRefusedOnFrom() {
        assertRefused(TODAY, TODAY.minusDays(1), "chat.usage.range.reversed");
        assertRefused(TODAY.minusDays(366), TODAY, "chat.usage.range.tooLong");
        assertThat(controller.usage(TODAY.minusDays(365), TODAY).from()).isEqualTo(TODAY.minusDays(365));
    }

    @Test
    void aMissingSumIsAnEmptyCellAndNeverZero() {
        when(report.byModel(any(Days.class))).thenReturn(List.of(new ModelUsage("gemini-3.5-flash", UNPRICED),
                new ModelUsage(null, new Tally(1, 0, 1, 0, null, null, null))));

        ResponseEntity<String> file = controller.export(jwt, new MockHttpServletRequest(), "model", TODAY, TODAY);

        verifyNoInteractions(audit);

        assertThat(file.getBody()).isEqualTo("\uFEFF\"Model\",\"Turns\",\"Partial turns\",\"Unknown turns\","
                + "\"Unpriced turns\",\"Input tokens\",\"Output tokens\",\"Cost (credits)\"\r\n"
                + "\"gemini-3.5-flash\",\"3\",\"1\",\"1\",\"2\",\"24\",\"6\",\"\"\r\n"
                + "\"\",\"1\",\"0\",\"1\",\"0\",\"\",\"\",\"\"\r\n");
        assertThat(file.getHeaders().getContentDisposition().getFilename())
                .isEqualTo("chat-usage-by-model-20261223-20261223.csv");
    }

    @Test
    void theMemberFileNeutralisesFormulasAndSaysHowManyMembersThereAre() {
        UUID known = UUID.randomUUID();
        UUID gone = UUID.randomUUID();
        Tally priced = new Tally(1, 0, 0, 0, 10L, 2L, new BigDecimal("0.036000"));
        when(report.byMember(any(), org.mockito.ArgumentMatchers.eq(1000), org.mockito.ArgumentMatchers.eq(0L)))
                .thenReturn(List.of(new MemberUsage(known, priced), new MemberUsage(gone, UNPRICED)));
        when(report.members(any())).thenReturn(1200L);
        when(users.findEmailsByIds(List.of(known, gone))).thenReturn(Map.of(known, "=cmd@example.com"));

        ResponseEntity<String> file = controller.export(jwt, new MockHttpServletRequest(), "member", TODAY, TODAY);

        assertThat(file.getBody()).contains("\"" + known + "\",\"'=cmd@example.com\",\"1\"")
                .contains("\"0.036000\"").contains("\"" + gone + "\",\"\",\"3\"");
        assertThat(file.getHeaders().getFirst("X-Total-Count")).isEqualTo("1200");
    }

    @Test
    void anExportWithFullEmailsIsRecordedBeforeTheEmailsAreRead() {
        when(report.byMember(any(), anyInt(), anyLong())).thenReturn(List.of());

        controller.export(jwt, new MockHttpServletRequest(), "member", TODAY, TODAY);

        InOrder order = inOrder(audit, users);
        order.verify(audit).recordOrRefuse(eq(ADMIN), eq("chat_usage.export"), eq("chat_usage"), eq(null), eq(null),
                any(), any(), any());
        order.verify(users).findEmailsByIds(any());
    }

    @Test
    void withoutTheIdentityKeyOnlyMaskedEmailsAreReadAndNothingIsRecorded() {
        doThrow(new AccessDeniedException("missing")).when(permissions)
                .require(ADMIN, Permission.USER_ACCOUNT_VIEW_PII);
        UUID member = UUID.randomUUID();
        when(report.byMember(any(), anyInt(), anyLong())).thenReturn(List.of(new MemberUsage(member, UNPRICED)));
        when(users.findMaskedEmailsByIds(List.of(member))).thenReturn(Map.of(member, "a***@example.com"));

        assertThat(controller.members(jwt, TODAY, TODAY, 0, 20).items().getFirst().email())
                .isEqualTo("a***@example.com");
        assertThat(controller.export(jwt, new MockHttpServletRequest(), "member", TODAY, TODAY).getBody())
                .contains("a***@example.com");
        verify(users, never()).findEmailsByIds(any());
        verifyNoInteractions(audit);
    }

    private void assertRefused(LocalDate from, LocalDate to, String code) {
        assertThatThrownBy(() -> controller.usage(from, to)).isInstanceOfSatisfying(ChatProblemException.class,
                refused -> assertThat(refused.fieldErrors().get("from").code()).isEqualTo(code));
    }
}
