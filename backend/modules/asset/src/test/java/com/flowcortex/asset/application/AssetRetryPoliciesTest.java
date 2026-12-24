package com.flowcortex.asset.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.jobs.api.PublicationRetryPolicy;
import java.time.Duration;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class AssetRetryPoliciesTest {

    /** From the first attempt to the last one: the waits between {@code maxAttempts} attempts. */
    private static Duration span(PublicationRetryPolicy policy) {
        return IntStream.range(1, policy.maxAttempts()).mapToObj(policy::delayAfter)
                .reduce(Duration.ZERO, Duration::plus);
    }

    @Test
    void aFileIsConfirmedForAboutTheDayAPendingFileLives() {
        PublicationRetryPolicy policy = new LibraryFileKeptRetryPolicy();
        UUID asset = UUID.randomUUID();

        assertThat(policy.eventType()).isEqualTo(LibraryFileKept.class);
        assertThat(policy.delayAfter(1)).isEqualTo(Duration.ofMinutes(1));
        assertThat(policy.delayAfter(100)).isEqualTo(Duration.ofMinutes(30));
        assertThat(span(policy)).isEqualTo(Duration.ofMinutes(24 * 60 + 31));
        assertThat(policy.critical()).isTrue();
        assertThat(policy.describe(new LibraryFileKept(asset))).isEqualTo("assetId=" + asset);
    }

    @Test
    void aPurgedFileIsReleasedForAWeek() {
        PublicationRetryPolicy policy = new AssetFileReleaseRetryPolicy();
        UUID asset = UUID.randomUUID();

        assertThat(policy.eventType()).isEqualTo(AssetFileReleaseRequested.class);
        assertThat(policy.delayAfter(1)).isEqualTo(Duration.ofMinutes(1));
        assertThat(policy.delayAfter(100)).isEqualTo(Duration.ofMinutes(60));
        assertThat(span(policy)).isEqualTo(Duration.ofDays(7).plusMinutes(3));
        assertThat(policy.critical()).isTrue();
        assertThat(policy.describe(new AssetFileReleaseRequested(asset, "media", "drive/s/a")))
                .isEqualTo("assetId=" + asset);
    }
}
