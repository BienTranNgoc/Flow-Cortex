package com.flowcortex.app.film;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.film.infrastructure.AssistantUsageStore;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The day's limit on questions in the database, whichever server counts. */
@Testcontainers
@SpringBootTest
class AssistantUsageStoreIT extends AbstractPostgresBootTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    private final UUID owner = UUID.randomUUID();

    @Autowired
    private AssistantUsageStore store;

    @Autowired
    private JdbcTemplate jdbc;

    private Map<String, Object> row(LocalDate day) {
        return jdbc.queryForMap("SELECT asks, input_tokens, output_tokens, credits FROM film_assistant_usage "
                + "WHERE owner_id = ? AND day = ?", owner, day);
    }

    /** Counts this many questions at the same moment, each on its own connection, as several servers would. */
    private List<Boolean> countedAtOnce(int questions, int perDay) throws Exception {
        CountDownLatch ready = new CountDownLatch(questions);
        try (ExecutorService threads = Executors.newFixedThreadPool(questions)) {
            List<Future<Boolean>> results = IntStream.range(0, questions).mapToObj(i -> threads.submit(() -> {
                ready.countDown();
                ready.await();
                return store.count(owner, DAY, perDay);
            })).toList();
            List<Boolean> counted = new ArrayList<>();
            for (Future<Boolean> result : results) {
                counted.add(result.get(30, TimeUnit.SECONDS));
            }
            return counted;
        }
    }

    @Test
    void theLastQuestionOfADayIsCountedOnceAndTheNextDayOpens() throws Exception {
        assertThat(countedAtOnce(2, 1)).as("the first row of a day").containsExactlyInAnyOrder(true, false);
        jdbc.update("UPDATE film_assistant_usage SET asks = 99 WHERE owner_id = ?", owner);

        assertThat(countedAtOnce(2, 100)).containsExactlyInAnyOrder(true, false);

        assertThat(row(DAY)).containsEntry("asks", 100);
        boolean nextDay = store.count(owner, DAY.plusDays(1), 100);
        assertThat(nextDay).isTrue();
        assertThat(row(DAY.plusDays(1))).containsEntry("asks", 1);
    }

    @Test
    void whatAnAnswerCostIsAddedToItsDay() {
        store.count(owner, DAY, 100);
        store.answered(owner, DAY, 4500, 90, new BigDecimal("0.25"));
        store.answered(owner, DAY, 500, 10, new BigDecimal("0.50"));

        assertThat(row(DAY)).containsEntry("asks", 1).containsEntry("input_tokens", 5000L)
                .containsEntry("output_tokens", 100L).containsEntry("credits", new BigDecimal("0.750000"));
    }
}
