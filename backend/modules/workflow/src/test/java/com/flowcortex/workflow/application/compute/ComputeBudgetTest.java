package com.flowcortex.workflow.application.compute;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.workflow.application.compute.ComputeException.Fault;
import com.flowcortex.workflow.application.document.TableData;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ComputeBudgetTest {

    private static TableData table(int rows) {
        return TableData.parse(IntStream.range(0, rows).mapToObj(i -> "{\"a\":" + (rows - i) + "}")
                .collect(Collectors.joining(",", "[", "]"))).orElseThrow();
    }

    private static void assertTooLarge(Runnable work) {
        assertThatThrownBy(work::run).isInstanceOfSatisfying(ComputeException.class,
                e -> assertThat(e.fault()).isEqualTo(Fault.TOO_LARGE));
    }

    @Test
    void theDeadlineStopsAComputationThatIsAlreadyRunning() {
        AtomicLong clock = new AtomicLong();
        ComputeBudget budget = new ComputeBudget(Duration.ofNanos(3), Long.MAX_VALUE, clock::getAndIncrement);
        TableQuery sort = new TableQuery(List.of(), null, List.of(), List.of(),
                List.of(new TableQuery.Sort("a", false)), 0);

        assertTooLarge(() -> TableComputer.compute(table(5_000), sort, budget));
        assertThat(clock.get()).as("stopped at the first reading past the deadline").isLessThanOrEqualTo(6);
    }

    @Test
    void theOutputIsCountedRowByRow() {
        TableQuery nothing = new TableQuery(List.of(), null, List.of(), List.of(), List.of(), 0);

        assertThatCode(() -> TableComputer.compute(table(2), nothing,
                new ComputeBudget(Duration.ofSeconds(5), 16))).doesNotThrowAnyException();
        assertTooLarge(() -> TableComputer.compute(table(2), nothing, new ComputeBudget(Duration.ofSeconds(5), 15)));
    }

    @Test
    void computedValuesCountEvenWhenTheirRowsAreDroppedLater() {
        TableQuery one = new TableQuery(List.of(), new TableQuery.Computed("b", Expression.parse("a * 1000000")),
                List.of(), List.of(), List.of(), 1);

        assertTooLarge(() -> TableComputer.compute(table(100), one, new ComputeBudget(Duration.ofSeconds(5), 500)));
    }
}
