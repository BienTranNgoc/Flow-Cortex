package com.flowcortex.settings.application;

import com.flowcortex.settings.infrastructure.AuthLookStore;
import com.flowcortex.settings.infrastructure.AuthLookStore.Period;
import com.flowcortex.settings.infrastructure.SettingStore;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.shared.web.UnprocessableEntityException;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The seasonal look schedule of the sign-in pages. Which period is live is computed from the clock on every
 * read. Every write takes one lock, reads the clock once and commits the period with its history, or neither.
 */
@Service
public class AuthLookService {

    /** The key the schedule's history is stored under, and its lock. */
    static final String HISTORY_KEY = "auth.look.schedule";
    private static final int ENDED_SHOWN = 10;
    private static final String EXCLUSION_VIOLATION = "23P01";
    private static final Logger LOG = LoggerFactory.getLogger(AuthLookService.class);

    /** The live and coming periods, earliest first, then the last ended ones, latest first. */
    public record Schedule(Instant now, List<Period> periods) {
    }

    @Schema(name = "AuthLookValues")
    public record Values(
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"christmas", "tet"}) String look,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant startsAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant endsAt) {

        static Values of(Period period) {
            return new Values(period.look(), period.startsAt(), period.endsAt());
        }
    }

    /** {@code previousValue} is null for a new period, {@code newValue} for a deleted one. */
    public record HistoryEntry(Values previousValue, Values newValue, UUID changedBy, Instant changedAt) {
    }

    private final AuthLookStore periods;
    private final SettingStore changes;
    private final TransactionTemplate writes;
    private final Clock clock;
    private final JsonMapper json;
    private final String loginUrl;

    public AuthLookService(AuthLookStore periods, SettingStore changes, PlatformTransactionManager transactions,
            Clock clock, JsonMapper json, @Value("${flowcortex.app.public-url:}") String publicUrl) {
        this.periods = periods;
        this.changes = changes;
        this.writes = new TransactionTemplate(transactions);
        this.clock = clock;
        this.json = json;
        String url = publicUrl == null ? "" : publicUrl.strip();
        this.loginUrl = url.isEmpty() ? null : (url.endsWith("/") ? url.substring(0, url.length() - 1) : url) + "/login";
    }

    /** The member app's sign-in address, or null when its public address is not configured. */
    public String loginUrl() {
        return loginUrl;
    }

    public Optional<Period> live() {
        return periods.findLive(now());
    }

    public Schedule schedule() {
        Instant now = now();
        return new Schedule(now,
                Stream.concat(periods.open(now).stream(), periods.ended(now, ENDED_SHOWN).stream()).toList());
    }

    /**
     * A null {@code startsAt} turns the look on now; only then does {@code replaceLive} end the live period
     * at the same instant.
     */
    public void create(String look, Instant startsAt, Instant endsAt, boolean replaceLive, UUID actor) {
        write(now -> {
            requireEnd(endsAt);
            Instant start = startsAt == null ? now : micros(startsAt);
            if (start.isBefore(now)) {
                throw refusal("auth_look_start_past", "startsAt", new LocalizedMessage("authLook.start.past"));
            }
            Instant end = micros(endsAt);
            requireAfter(end, now, start);
            Period replaced = startsAt == null && replaceLive ? periods.findLive(now).orElse(null) : null;
            requireNoOverlap(start, end, replaced == null ? null : replaced.id(), now);
            if (replaced != null) {
                change(replaced, endingAt(replaced, now, actor, now), actor, now);
            }
            Period created = new Period(UUID.randomUUID(), look, start, end, 1, actor, now);
            periods.insert(created);
            record(null, created, actor, now);
        });
    }

    /** Moves the end of a live or coming period; the same end again changes nothing. */
    public void updateEnd(UUID id, Instant endsAt, int version, UUID actor) {
        write(now -> {
            Period period = current(id, version, now);
            if (!period.endsAt().isAfter(now)) {
                throw notEditable(period, now);
            }
            requireEnd(endsAt);
            Instant end = micros(endsAt);
            requireAfter(end, now, period.startsAt());
            if (end.equals(period.endsAt())) {
                return;
            }
            requireNoOverlap(period.startsAt(), end, id, now);
            change(period, endingAt(period, end, actor, now), actor, now);
        });
    }

    /** Ends the live period now. */
    public void end(UUID id, int version, UUID actor) {
        write(now -> {
            Period period = current(id, version, now);
            if (period.startsAt().isAfter(now) || !period.endsAt().isAfter(now)) {
                throw notEditable(period, now);
            }
            change(period, endingAt(period, now, actor, now), actor, now);
        });
    }

    /** Deletes a period that has not started. */
    public void delete(UUID id, int version, UUID actor) {
        write(now -> {
            Period period = current(id, version, now);
            if (!period.startsAt().isAfter(now)) {
                throw notEditable(period, now);
            }
            periods.delete(id);
            record(period, null, actor, now);
        });
    }

    /** Newest first. */
    public PageView<HistoryEntry> history(int page, int size) {
        List<HistoryEntry> items = changes.history(HISTORY_KEY, page, size).stream()
                .map(row -> new HistoryEntry(values(row.previousValue()), values(row.newValue()), row.changedBy(),
                        row.changedAt()))
                .toList();
        return new PageView<>(items, page, size, changes.countHistory(HISTORY_KEY));
    }

    private interface Change {

        void apply(Instant now);
    }

    private void write(Change change) {
        Instant[] judgedAt = new Instant[1];
        try {
            writes.executeWithoutResult(status -> {
                changes.lockKey(HISTORY_KEY);
                judgedAt[0] = now();
                change.apply(judgedAt[0]);
            });
        } catch (DataIntegrityViolationException e) {
            if (e.getMostSpecificCause() instanceof SQLException sql && EXCLUSION_VIOLATION.equals(sql.getSQLState())) {
                throw overlap(null, judgedAt[0]);
            }
            throw e;
        }
    }

    private Instant now() {
        return micros(clock.instant());
    }

    /** The database keeps microseconds; comparing at a finer grain would see changes that are not there. */
    private static Instant micros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    private Period current(UUID id, int version, Instant now) {
        Period period = periods.find(id)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("authLook.notFound")));
        if (period.version() != version) {
            throw new AuthLookConflictException(AuthLookConflictException.STALE,
                    new LocalizedMessage("authLook.stale"), period, now);
        }
        return period;
    }

    private void requireNoOverlap(Instant start, Instant end, UUID except, Instant now) {
        periods.findOverlapping(start, end, except).ifPresent(other -> {
            throw overlap(other, now);
        });
    }

    private static Period endingAt(Period period, Instant end, UUID actor, Instant now) {
        return new Period(period.id(), period.look(), period.startsAt(), end, period.version() + 1, actor, now);
    }

    private void change(Period before, Period after, UUID actor, Instant now) {
        periods.update(after);
        record(before, after, actor, now);
    }

    private void record(Period before, Period after, UUID actor, Instant now) {
        changes.insertChange(UUID.randomUUID(), HISTORY_KEY, text(before), text(after), actor, now, null);
        Period period = after == null ? before : after;
        LOG.info("settings.authLook outcome={} periodId={} look={}",
                before == null ? "created" : after == null ? "deleted" : "updated", period.id(), period.look());
    }

    private String text(Period period) {
        return period == null ? null : json.writeValueAsString(Values.of(period));
    }

    private Values values(String text) {
        return text == null ? null : json.readValue(text, Values.class);
    }

    private static void requireEnd(Instant endsAt) {
        if (endsAt == null) {
            throw refusal("auth_look_end_required", "endsAt", new LocalizedMessage("authLook.end.required"));
        }
    }

    private static void requireAfter(Instant end, Instant now, Instant start) {
        if (!end.isAfter(now)) {
            throw refusal("auth_look_end_past", "endsAt", new LocalizedMessage("authLook.end.past"));
        }
        if (!end.isAfter(start)) {
            throw refusal("auth_look_end_before_start", "endsAt", new LocalizedMessage("authLook.end.beforeStart"));
        }
    }

    private static UnprocessableEntityException refusal(String code, String field, LocalizedMessage reason) {
        return new UnprocessableEntityException(new LocalizedMessage("authLook.invalid"), code,
                Map.of(field, reason));
    }

    private static AuthLookConflictException overlap(Period other, Instant now) {
        return new AuthLookConflictException(AuthLookConflictException.OVERLAP,
                new LocalizedMessage("authLook.overlap"), other, now);
    }

    private static AuthLookConflictException notEditable(Period period, Instant now) {
        return new AuthLookConflictException(AuthLookConflictException.NOT_EDITABLE,
                new LocalizedMessage("authLook.notEditable"), period, now);
    }
}
