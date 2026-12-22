package com.flowcortex.chat.web;

import com.flowcortex.chat.turn.TurnUsageReport;
import com.flowcortex.chat.turn.TurnUsageReport.DayUsage;
import com.flowcortex.chat.turn.TurnUsageReport.Days;
import com.flowcortex.chat.turn.TurnUsageReport.MemberUsage;
import com.flowcortex.chat.turn.TurnUsageReport.ModelUsage;
import com.flowcortex.chat.turn.TurnUsageReport.Tally;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.security.authz.RequirePermission;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.user.api.UserDirectory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/admin/chat/usage} — what the member chat used and cost, by day, by model and by member. Days are
 * Vietnam days and both ends are included; without a range it covers the last 30 days. Whoever may read the model
 * prices may read this.
 */
@RestController
@RequestMapping("/api/v1/admin/chat/usage")
class AdminChatUsageController {

    static final int MAX_EXPORT_ROWS = 1000;
    private static final int DEFAULT_DAYS = 30;
    private static final int MAX_DAYS = 366;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_PAGE = Integer.MAX_VALUE / MAX_PAGE_SIZE;
    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);
    private static final List<String> TALLY_HEADER = List.of("Turns", "Partial turns", "Unknown turns",
            "Unpriced turns", "Input tokens", "Output tokens", "Cost (credits)");

    private final TurnUsageReport report;
    private final UserDirectory users;
    private final Clock clock;

    AdminChatUsageController(TurnUsageReport report, UserDirectory users, Clock clock) {
        this.report = report;
        this.users = users;
        this.clock = clock;
    }

    @Schema(name = "AdminChatUsage")
    record UsageView(
            @Schema(requiredMode = RequiredMode.REQUIRED) LocalDate from,
            @Schema(requiredMode = RequiredMode.REQUIRED) LocalDate to,
            @Schema(requiredMode = RequiredMode.REQUIRED) Tally total,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<DayUsage> days,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<ModelUsage> models) {
    }

    /** {@code email} is null once the account is gone. */
    @Schema(name = "AdminChatUsageMember")
    record MemberUsageView(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID memberId,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) String email,
            @Schema(requiredMode = RequiredMode.REQUIRED) Tally usage) {
    }

    @Operation(operationId = "getAdminChatUsage")
    @RequirePermission(Permission.AI_MODEL_VIEW)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    UsageView usage(
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to) {
        Days days = days(from, to);
        return new UsageView(days.from(), days.to(), report.total(days), report.byDay(days), report.byModel(days));
    }

    @Operation(operationId = "listAdminChatUsageMembers")
    @RequirePermission(Permission.AI_MODEL_VIEW)
    @GetMapping(value = "/members", produces = MediaType.APPLICATION_JSON_VALUE)
    PageView<MemberUsageView> members(
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
        Days days = days(from, to);
        return new PageView<>(memberRows(days, size, (long) page * size), page, size, report.members(days));
    }

    /** One of the three tables as a CSV of at most 1000 rows; {@code X-Total-Count} is how many rows there are. */
    @Operation(operationId = "exportAdminChatUsage")
    @RequirePermission(Permission.AI_MODEL_VIEW)
    @GetMapping(value = "/export", produces = "text/csv")
    ResponseEntity<String> export(
            @Parameter(schema = @Schema(allowableValues = {"day", "model", "member"}))
            @RequestParam @Pattern(regexp = "day|model|member") String by,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to) {
        Days days = days(from, to);
        List<List<Object>> rows = switch (by) {
            case "day" -> report.byDay(days).stream().map(row -> cells(row.usage(), row.day())).toList();
            case "model" -> report.byModel(days).stream().map(row -> cells(row.usage(), row.modelKey())).toList();
            default -> memberRows(days, MAX_EXPORT_ROWS, 0).stream()
                    .map(row -> cells(row.usage(), row.memberId(), row.email())).toList();
        };
        List<String> header = new ArrayList<>(switch (by) {
            case "day" -> List.of("Day");
            case "model" -> List.of("Model");
            default -> List.of("Member ID", "Member email");
        });
        header.addAll(TALLY_HEADER);
        long total = "member".equals(by) ? report.members(days) : rows.size();
        String fileName = "chat-usage-by-" + by + "-" + DateTimeFormatter.BASIC_ISO_DATE.format(days.from()) + "-"
                + DateTimeFormatter.BASIC_ISO_DATE.format(days.to()) + ".csv";
        return ResponseEntity.ok()
                .contentType(CSV)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .header("X-Total-Count", Long.toString(total))
                .body(UsageCsv.render(header, rows));
    }

    private List<MemberUsageView> memberRows(Days days, int limit, long offset) {
        List<MemberUsage> rows = report.byMember(days, limit, offset);
        Map<UUID, String> emails = users.findEmailsByIds(rows.stream().map(MemberUsage::memberId).toList());
        return rows.stream().map(row -> new MemberUsageView(row.memberId(), emails.get(row.memberId()), row.usage()))
                .toList();
    }

    private static List<Object> cells(Tally usage, Object... keys) {
        List<Object> cells = new ArrayList<>(Arrays.asList(keys));
        cells.addAll(Arrays.asList(usage.turns(), usage.partialTurns(), usage.unknownTurns(), usage.unpricedTurns(),
                usage.inputTokens(), usage.outputTokens(), usage.costCredits()));
        return cells;
    }

    private Days days(LocalDate from, LocalDate to) {
        LocalDate last = to == null ? LocalDate.now(clock.withZone(TurnUsageReport.DAY_ZONE)) : to;
        LocalDate first = from == null ? last.minusDays(DEFAULT_DAYS - 1L) : from;
        if (first.isAfter(last)) {
            throw ChatProblemException.validationFailed(
                    Map.of("from", new LocalizedMessage("chat.usage.range.reversed")));
        }
        if (ChronoUnit.DAYS.between(first, last) >= MAX_DAYS) {
            throw ChatProblemException.validationFailed(
                    Map.of("from", new LocalizedMessage("chat.usage.range.tooLong", MAX_DAYS)));
        }
        return new Days(first, last);
    }
}
