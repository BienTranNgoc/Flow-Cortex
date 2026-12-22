package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.turn.TurnUsageReport;
import com.flowcortex.chat.turn.TurnUsageReport.Days;
import com.flowcortex.chat.turn.TurnUsageReport.MemberUsage;
import com.flowcortex.chat.turn.TurnUsageReport.ModelUsage;
import com.flowcortex.chat.turn.TurnUsageReport.Tally;
import com.flowcortex.user.api.UserDirectory;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class AdminChatUsageControllerTest {

    /** 01:30 on the 23rd in Vietnam. */
    private static final Instant NOW = Instant.parse("2026-12-22T18:30:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 23);
    private static final Tally UNPRICED = new Tally(3, 1, 1, 2, 24L, 6L, null);

    private final TurnUsageReport report = mock(TurnUsageReport.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final AdminChatUsageController controller = new AdminChatUsageController(report, users,
            Clock.fixed(NOW, ZoneOffset.UTC));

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

        ResponseEntity<String> file = controller.export("model", TODAY, TODAY);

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

        ResponseEntity<String> file = controller.export("member", TODAY, TODAY);

        assertThat(file.getBody()).contains("\"" + known + "\",\"'=cmd@example.com\",\"1\"")
                .contains("\"0.036000\"").contains("\"" + gone + "\",\"\",\"3\"");
        assertThat(file.getHeaders().getFirst("X-Total-Count")).isEqualTo("1200");
    }

    private void assertRefused(LocalDate from, LocalDate to, String code) {
        assertThatThrownBy(() -> controller.usage(from, to)).isInstanceOfSatisfying(ChatProblemException.class,
                refused -> assertThat(refused.fieldErrors().get("from").code()).isEqualTo(code));
    }
}
