package com.flowcortex.billing.plan;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class RenewalWindowTest {

    @Test
    void itOpensAtVietnamMidnightSevenDaysBeforeTheDayThePeriodEnds() {
        // 23 January 15:00 in Vietnam opens at 00:00 on 16 January, which is 17:00 on the 15th in UTC.
        assertThat(RenewalWindow.opensAt(Instant.parse("2027-01-23T08:00:00Z")))
                .isEqualTo(Instant.parse("2027-01-15T17:00:00Z"));
    }

    @Test
    void theDayIsTheVietnamOneNotTheUtcOne() {
        // 17:30 UTC on 22 January is already the 23rd in Vietnam.
        assertThat(RenewalWindow.opensAt(Instant.parse("2027-01-22T17:30:00Z")))
                .isEqualTo(Instant.parse("2027-01-15T17:00:00Z"));
        assertThat(RenewalWindow.opensAt(Instant.parse("2027-01-22T16:59:59Z")))
                .isEqualTo(Instant.parse("2027-01-14T17:00:00Z"));
    }

    @Test
    void itReachesBackIntoAShortMonth() {
        assertThat(RenewalWindow.opensAt(Instant.parse("2027-03-03T03:00:00Z")))
                .isEqualTo(Instant.parse("2027-02-23T17:00:00Z"));
    }
}
