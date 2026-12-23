package com.flowcortex.app.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.settings.application.AuthLookConflictException;
import com.flowcortex.settings.application.AuthLookService;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** The look period table and two writers at once, against Postgres. Not transactional: the writers commit. */
@SpringBootTest
class AuthLookStoreIT extends AbstractPostgresBootTest {

    private static final Instant BASE = Instant.parse("2100-01-01T00:00:00Z");

    @Autowired
    private AuthLookService looks;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void clear() {
        jdbc.update("DELETE FROM auth_look_period");
        jdbc.update("DELETE FROM app_setting_change WHERE key = 'auth.look.schedule'");
    }

    @Test
    void theTableRefusesABadRangeAnUnknownLookAndAnOverlap() {
        insert("christmas", 0, 10);

        assertThatThrownBy(() -> insert("tet", 20, 20)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert("default", 20, 30)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert("tet", 9, 30)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("auth_look_period_no_overlap");
        insert("tet", 10, 20);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_look_period", Integer.class)).isEqualTo(2);
    }

    @Test
    void ofTwoOverlappingSavesAtOnceOneWinsAndOneReadsTheOverlap() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> outcomes = new ArrayList<>();
        try (ExecutorService writers = Executors.newFixedThreadPool(2)) {
            for (String look : List.of("christmas", "tet")) {
                outcomes.add(writers.submit(() -> {
                    start.await();
                    try {
                        looks.create(look, BASE, BASE.plus(Duration.ofDays(5)), false, UUID.randomUUID());
                        return "saved";
                    } catch (AuthLookConflictException refused) {
                        return refused.getCode();
                    }
                }));
            }
            start.countDown();
        }

        assertThat(List.of(outcomes.get(0).get(), outcomes.get(1).get()))
                .containsExactlyInAnyOrder("saved", "auth_look_overlap");
        assertThat(looks.history(0, 20).total()).isEqualTo(1);
    }

    @Test
    void historyReadsBackTheValuesAsStored() {
        looks.create("tet", BASE, BASE.plus(Duration.ofDays(1)), false, UUID.randomUUID());

        assertThat(looks.history(0, 20).items()).singleElement().satisfies(entry -> {
            assertThat(entry.previousValue()).isNull();
            assertThat(entry.newValue())
                    .isEqualTo(new AuthLookService.Values("tet", BASE, BASE.plus(Duration.ofDays(1))));
        });
        assertThat(looks.live()).isEmpty();
    }

    private void insert(String look, int fromDay, int toDay) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        jdbc.update("INSERT INTO auth_look_period (id, look, starts_at, ends_at, version, created_at, updated_at) "
                        + "VALUES (?, ?, ?::timestamptz, ?::timestamptz, 1, ?::timestamptz, ?::timestamptz)",
                UUID.randomUUID(), look, BASE.plus(Duration.ofDays(fromDay)).toString(),
                BASE.plus(Duration.ofDays(toDay)).toString(), now.toString(), now.toString());
    }
}
