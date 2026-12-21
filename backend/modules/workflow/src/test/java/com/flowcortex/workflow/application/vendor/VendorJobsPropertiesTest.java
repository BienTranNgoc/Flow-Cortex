package com.flowcortex.workflow.application.vendor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class VendorJobsPropertiesTest {

    @Test
    void acceptsPositiveDurationsAndNullForBeanValidation() {
        VendorJobsProperties valid = new VendorJobsProperties(
                true, new VendorJobsProperties.Cleanup(true, Duration.ofMinutes(5)), Duration.ofDays(7));
        assertThat(valid.resumeEnabled()).isTrue();
        assertThat(valid.cleanup().enabled()).isTrue();
        assertThat(valid.cleanup().interval()).isEqualTo(Duration.ofMinutes(5));
        assertThat(valid.retention()).isEqualTo(Duration.ofDays(7));

        VendorJobsProperties nulls = new VendorJobsProperties(
                false, new VendorJobsProperties.Cleanup(false, null), null);
        assertThat(nulls.retention()).isNull();
        assertThat(nulls.cleanup().interval()).isNull();
        assertThat(new VendorJobsConfig()).isNotNull();
    }

    @Test
    void rejectsZeroOrNegativeRetention() {
        VendorJobsProperties.Cleanup cleanup = new VendorJobsProperties.Cleanup(true, Duration.ofMinutes(1));

        assertThatThrownBy(() -> new VendorJobsProperties(true, cleanup, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("retention");
        assertThatThrownBy(() -> new VendorJobsProperties(true, cleanup, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("retention");
    }

    @Test
    void rejectsZeroOrNegativeCleanupInterval() {
        assertThatThrownBy(() -> new VendorJobsProperties.Cleanup(true, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cleanup.interval");
        assertThatThrownBy(() -> new VendorJobsProperties.Cleanup(true, Duration.ofMillis(-5)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cleanup.interval");
    }
}
