package com.flowcortex.billing.plan;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class PlanMonthTest {

    @Test
    void theEndIsTheSameDayAndTimeOneMonthLater() {
        assertEnds("2026-12-23T10:15:00+07:00", "2027-01-23T10:15:00+07:00");
    }

    @Test
    void aShorterMonthEndsOnItsLastDay() {
        assertEnds("2027-01-31T10:00:00+07:00", "2027-02-28T10:00:00+07:00");
        assertEnds("2028-01-31T10:00:00+07:00", "2028-02-29T10:00:00+07:00");
    }

    @Test
    void theDayIsTheOneInVietnam() {
        // 30 January in UTC is already 31 January in Vietnam.
        assertEnds("2027-01-30T18:00:00Z", "2027-02-27T18:00:00Z");
    }

    private static void assertEnds(String start, String end) {
        assertThat(PlanMonth.after(Instant.parse(start))).isEqualTo(Instant.parse(end));
    }
}
