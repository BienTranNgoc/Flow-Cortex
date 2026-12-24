package com.flowcortex.settings.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.flowcortex.settings.application.AuthLookService.HistoryEntry;
import com.flowcortex.settings.infrastructure.AuthLookStore;
import com.flowcortex.settings.infrastructure.AuthLookStore.Period;
import com.flowcortex.settings.infrastructure.SettingStore;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

class AuthLookServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");
    private static final Instant TOMORROW = NOW.plus(Duration.ofDays(1));
    private static final Instant NEXT_WEEK = NOW.plus(Duration.ofDays(7));

    private final MutableClock clock = new MutableClock();
    private final MemoryPeriods periods = new MemoryPeriods();
    private final MemoryChanges changes = new MemoryChanges();
    private final AuthLookService service = service("https://app.example.com/");
    private final UUID admin = UUID.randomUUID();

    private AuthLookService service(String publicUrl) {
        return new AuthLookService(periods, changes, mock(PlatformTransactionManager.class), clock,
                JsonMapper.builder().build(), publicUrl);
    }

    @Test
    void theLoginAddressComesFromThePublicAddressAndIsNullWithoutOne() {
        assertThat(service.loginUrl()).isEqualTo("https://app.example.com/login");
        assertThat(service("https://app.example.com").loginUrl()).isEqualTo("https://app.example.com/login");
        assertThat(service(" ").loginUrl()).isNull();
        assertThat(service(null).loginUrl()).isNull();
    }

    @Test
    void aPeriodIsLiveFromItsStartUntilJustBeforeItsEnd() {
        service.create("christmas", TOMORROW, NEXT_WEEK, false, admin);
        assertThat(service.live()).isEmpty();

        clock.now = TOMORROW;
        assertThat(service.live()).map(Period::look).contains("christmas");
        clock.now = NEXT_WEEK.minusNanos(1000);
        assertThat(service.live()).isPresent();
        clock.now = NEXT_WEEK;
        assertThat(service.live()).isEmpty();
    }

    @Test
    void turningOnNowStartsAtTheClockAndRecordsOneEntry() {
        service.create("tet", null, TOMORROW, false, admin);

        Period created = only();
        assertThat(created.startsAt()).isEqualTo(NOW);
        assertThat(created.version()).isEqualTo(1);
        assertThat(created.updatedBy()).isEqualTo(admin);
        assertThat(service.history(0, 20).items()).singleElement().satisfies(entry -> {
            assertThat(entry.previousValue()).isNull();
            assertThat(entry.newValue()).isEqualTo(new AuthLookService.Values("tet", NOW, TOMORROW));
            assertThat(entry.changedBy()).isEqualTo(admin);
            assertThat(entry.changedAt()).isEqualTo(NOW);
        });
    }

    @Test
    void replacingTheLiveLookEndsItAtTheSameInstantAndRecordsBoth() {
        service.create("christmas", null, NEXT_WEEK, false, admin);
        clock.now = TOMORROW;

        service.create("tet", null, NEXT_WEEK, true, admin);

        assertThat(service.schedule().periods()).extracting(Period::look, Period::endsAt, Period::version)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("tet", NEXT_WEEK, 1),
                        org.assertj.core.groups.Tuple.tuple("christmas", TOMORROW, 2));
        assertThat(service.history(0, 20).total()).isEqualTo(3);
    }

    @Test
    void anOverlapIsRefusedWithTheOtherPeriodAndAdjacentPeriodsAreAccepted() {
        service.create("christmas", null, TOMORROW, false, admin);
        Period christmas = only();

        refusedConflict(() -> service.create("tet", null, NEXT_WEEK, false, admin), "auth_look_overlap", christmas);
        refusedConflict(() -> service.create("tet", NOW.plusSeconds(60), NEXT_WEEK, true, admin),
                "auth_look_overlap", christmas);
        assertThat(periods.rows).hasSize(1);

        service.create("tet", TOMORROW, NEXT_WEEK, false, admin);
        assertThat(periods.rows).hasSize(2);
    }

    @Test
    void replaceLiveStillRefusesAnOverlapWithAComingPeriodAndChangesNothing() {
        service.create("christmas", null, TOMORROW, false, admin);
        service.create("tet", TOMORROW, NEXT_WEEK, false, admin);
        Period coming = service.schedule().periods().get(1);

        refusedConflict(() -> service.create("tet", null, NEXT_WEEK, true, admin), "auth_look_overlap", coming);

        assertThat(service.schedule().periods()).extracting(Period::endsAt).containsExactly(TOMORROW, NEXT_WEEK);
    }

    @Test
    void timesAreRefusedWithACodePerCase() {
        refusedTime(() -> service.create("tet", null, null, false, admin), "auth_look_end_required", "endsAt");
        refusedTime(() -> service.create("tet", null, NOW, false, admin), "auth_look_end_past", "endsAt");
        refusedTime(() -> service.create("tet", NEXT_WEEK, TOMORROW, false, admin), "auth_look_end_before_start",
                "endsAt");
        refusedTime(() -> service.create("tet", NOW.minusSeconds(1), TOMORROW, false, admin), "auth_look_start_past",
                "startsAt");
        assertThat(periods.rows).isEmpty();
        assertThat(changes.rows).isEmpty();
    }

    @Test
    void theEndOfALiveOrComingPeriodMovesOnceAndTheSameEndChangesNothing() {
        service.create("christmas", TOMORROW, NEXT_WEEK, false, admin);
        UUID id = only().id();
        Instant later = NEXT_WEEK.plusSeconds(3600);

        service.updateEnd(id, later, 1, admin);
        service.updateEnd(id, later, 2, admin);

        assertThat(only().endsAt()).isEqualTo(later);
        assertThat(only().version()).isEqualTo(2);
        assertThat(service.history(0, 20).items()).hasSize(2).first().satisfies(entry -> {
            assertThat(entry.previousValue().endsAt()).isEqualTo(NEXT_WEEK);
            assertThat(entry.newValue().endsAt()).isEqualTo(later);
        });
        refusedTime(() -> service.updateEnd(id, null, 2, admin), "auth_look_end_required", "endsAt");
        refusedTime(() -> service.updateEnd(id, NOW, 2, admin), "auth_look_end_past", "endsAt");
        refusedTime(() -> service.updateEnd(id, TOMORROW, 2, admin), "auth_look_end_before_start", "endsAt");
    }

    @Test
    void movingAnEndOntoTheNextPeriodIsRefused() {
        service.create("christmas", null, TOMORROW, false, admin);
        service.create("tet", TOMORROW, NEXT_WEEK, false, admin);
        List<Period> both = service.schedule().periods();

        refusedConflict(() -> service.updateEnd(both.get(0).id(), NEXT_WEEK, 1, admin), "auth_look_overlap",
                both.get(1));
    }

    @Test
    void endingNowAndDeletingEachRecordOneEntry() {
        service.create("christmas", null, TOMORROW, false, admin);
        service.create("tet", TOMORROW, NEXT_WEEK, false, admin);
        List<Period> both = service.schedule().periods();
        clock.now = NOW.plusSeconds(60);

        service.end(both.get(0).id(), 1, admin);
        service.delete(both.get(1).id(), 1, admin);

        assertThat(only().endsAt()).isEqualTo(clock.now);
        assertThat(service.live()).isEmpty();
        List<HistoryEntry> history = service.history(0, 2).items();
        assertThat(history).hasSize(2);
        assertThat(history).filteredOn(entry -> entry.newValue() == null).singleElement()
                .satisfies(entry -> assertThat(entry.previousValue().look()).isEqualTo("tet"));
    }

    @Test
    void aStaleVersionNamesTheCurrentPeriod() {
        service.create("christmas", null, TOMORROW, false, admin);
        UUID id = only().id();
        service.updateEnd(id, NEXT_WEEK, 1, admin);
        Period current = only();

        refusedConflict(() -> service.updateEnd(id, NEXT_WEEK, 1, admin), "auth_look_stale", current);
        refusedConflict(() -> service.end(id, 1, admin), "auth_look_stale", current);
        refusedConflict(() -> service.delete(id, 1, admin), "auth_look_stale", current);
    }

    @Test
    void aPeriodInTheWrongStateIsNotEditableAndAnUnknownOneIsNotFound() {
        service.create("christmas", null, TOMORROW, false, admin);
        service.create("tet", TOMORROW, NEXT_WEEK, false, admin);
        List<Period> both = service.schedule().periods();

        refusedConflict(() -> service.delete(both.get(0).id(), 1, admin), "auth_look_not_editable", both.get(0));
        refusedConflict(() -> service.end(both.get(1).id(), 1, admin), "auth_look_not_editable", both.get(1));
        clock.now = TOMORROW;
        refusedConflict(() -> service.end(both.get(0).id(), 1, admin), "auth_look_not_editable", both.get(0));
        refusedConflict(() -> service.updateEnd(both.get(0).id(), NEXT_WEEK, 1, admin), "auth_look_not_editable",
                both.get(0));
        assertThatThrownBy(() -> service.end(UUID.randomUUID(), 1, admin)).isInstanceOf(NotFoundException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"23P01", "23514"})
    void onlyAnExclusionViolationFromTheDatabaseReadsAsAnOverlap(String sqlState) {
        periods.failure = new DataIntegrityViolationException("refused", new SQLException("refused", sqlState));

        assertThatThrownBy(() -> service.create("tet", null, TOMORROW, false, admin)).satisfies(thrown -> {
            if (sqlState.equals("23P01")) {
                assertThat(thrown).isInstanceOfSatisfying(AuthLookConflictException.class, refused -> {
                    assertThat(refused.getCode()).isEqualTo("auth_look_overlap");
                    assertThat(refused.period()).isNull();
                });
            } else {
                assertThat(thrown).isSameAs(periods.failure);
            }
        });
    }

    private Period only() {
        return periods.rows.values().stream().filter(period -> period.endsAt().isAfter(NOW)).reduce((a, b) -> {
            throw new AssertionError("more than one period");
        }).orElseThrow();
    }

    private static void refusedConflict(Runnable change, String code, Period period) {
        assertThatThrownBy(change::run).isInstanceOfSatisfying(AuthLookConflictException.class, refused -> {
            assertThat(refused.getCode()).isEqualTo(code);
            assertThat(refused.period()).isEqualTo(period);
        });
    }

    private static void refusedTime(Runnable change, String code, String field) {
        assertThatThrownBy(change::run).isInstanceOfSatisfying(UnprocessableEntityException.class, refused -> {
            assertThat(refused.getCode()).isEqualTo(code);
            assertThat(refused.getErrors()).containsOnlyKeys(field);
        });
    }

    private static final class MutableClock extends Clock {

        private Instant now = NOW;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static final class MemoryPeriods extends AuthLookStore {

        private final Map<UUID, Period> rows = new LinkedHashMap<>();
        private RuntimeException failure;

        MemoryPeriods() {
            super(null);
        }

        @Override
        public Optional<Period> find(UUID id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public Optional<Period> findLive(Instant now) {
            return rows.values().stream()
                    .filter(period -> !period.startsAt().isAfter(now) && period.endsAt().isAfter(now))
                    .findFirst();
        }

        @Override
        public List<Period> open(Instant now) {
            return rows.values().stream().filter(period -> period.endsAt().isAfter(now))
                    .sorted(Comparator.comparing(Period::startsAt)).toList();
        }

        @Override
        public List<Period> ended(Instant now, int limit) {
            return rows.values().stream().filter(period -> !period.endsAt().isAfter(now))
                    .sorted(Comparator.comparing(Period::endsAt).reversed()).limit(limit).toList();
        }

        @Override
        public Optional<Period> findOverlapping(Instant start, Instant end, UUID except) {
            return rows.values().stream()
                    .filter(period -> !period.id().equals(except))
                    .filter(period -> period.startsAt().isBefore(end) && period.endsAt().isAfter(start))
                    .min(Comparator.comparing(Period::startsAt));
        }

        @Override
        public void insert(Period period) {
            if (failure != null) {
                throw failure;
            }
            rows.put(period.id(), period);
        }

        @Override
        public void update(Period period) {
            rows.put(period.id(), period);
        }

        @Override
        public void delete(UUID id) {
            rows.remove(id);
        }
    }

    private static final class MemoryChanges extends SettingStore {

        private final List<StoredChange> rows = new ArrayList<>();

        MemoryChanges() {
            super(null);
        }

        @Override
        public void lockKey(String key) {
            assertThat(key).isEqualTo("auth.look.schedule");
        }

        @Override
        public void insertChange(UUID id, String key, String previous, String next, UUID actor, Instant at,
                String reason) {
            rows.add(new StoredChange(id, key, previous, next, actor, reason, at));
        }

        @Override
        public List<StoredChange> history(String key, int page, int size) {
            return rows.reversed().stream().skip((long) page * size).limit(size).toList();
        }

        @Override
        public long countHistory(String key) {
            return rows.size();
        }
    }
}
