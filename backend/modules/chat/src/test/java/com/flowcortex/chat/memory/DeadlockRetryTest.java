package com.flowcortex.chat.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class DeadlockRetryTest {

    private static RuntimeException failing(String sqlState) {
        return new DataAccessResourceFailureException("statement failed", new SQLException("boom", sqlState));
    }

    /** Throws {@code first} on call one and, when given, {@code second} on call two; then answers "done". */
    private static Supplier<String> work(AtomicInteger calls, RuntimeException first, RuntimeException second) {
        return () -> {
            int call = calls.incrementAndGet();
            if (call == 1 && first != null) {
                throw first;
            }
            if (call == 2 && second != null) {
                throw second;
            }
            return "done";
        };
    }

    @Test
    void aDeadlockOnTheFirstCallIsRetriedOnceAndTheSecondResultIsReturned() {
        AtomicInteger calls = new AtomicInteger();

        String result = DeadlockRetry.once(work(calls, failing("40P01"), null));

        assertThat(result).isEqualTo("done");
        assertThat(calls).hasValue(2);
    }

    @Test
    void aDeadlockNestedTwoCausesDeepIsRetried() {
        AtomicInteger calls = new AtomicInteger();
        RuntimeException nested = new IllegalStateException("outer",
                new RuntimeException("middle", new SQLException("deadlock detected", "40P01")));

        String result = DeadlockRetry.once(work(calls, nested, null));

        assertThat(result).isEqualTo("done");
        assertThat(calls).hasValue(2);
    }

    @Test
    void twoDeadlocksInARowPropagateTheSecondException() {
        AtomicInteger calls = new AtomicInteger();
        RuntimeException second = failing("40P01");

        assertThatThrownBy(() -> DeadlockRetry.once(work(calls, failing("40P01"), second))).isSameAs(second);
        assertThat(calls).hasValue(2);
    }

    @Test
    void anotherSqlStateOrANonSqlFailurePropagatesAtOnce() {
        for (RuntimeException other : new RuntimeException[] {failing("40001"), failing("23505"),
                new IllegalStateException("no sql here")}) {
            AtomicInteger calls = new AtomicInteger();

            assertThatThrownBy(() -> DeadlockRetry.once(work(calls, other, null))).isSameAs(other);
            assertThat(calls).as(other.getMessage()).hasValue(1);
        }
    }

    @Test
    void aSuccessfulCallRunsOnce() {
        AtomicInteger calls = new AtomicInteger();

        assertThat(DeadlockRetry.once(work(calls, null, null))).isEqualTo("done");
        assertThat(calls).hasValue(1);
    }
}
