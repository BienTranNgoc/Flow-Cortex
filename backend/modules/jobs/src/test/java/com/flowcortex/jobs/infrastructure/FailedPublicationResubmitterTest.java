package com.flowcortex.jobs.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.jobs.api.PublicationRetryPolicy;
import com.flowcortex.jobs.application.PublicationRetryPolicies;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.modulith.events.core.EventPublicationRepository;

class FailedPublicationResubmitterTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:10:00Z");

    @Test
    void runResubmitsDueAndDeletesAndCountsExhaustedPublications() {
        FailedEventPublications failed = mock(FailedEventPublications.class);
        EventPublicationRepository publications = mock(EventPublicationRepository.class);
        SimpleMeterRegistry meters = new SimpleMeterRegistry();

        PublicationRetryPolicy criticalPolicy = new PublicationRetryPolicy() {
            @Override
            public Class<?> eventType() {
                return CriticalEvent.class;
            }

            @Override
            public int maxAttempts() {
                return 2;
            }

            @Override
            public Duration delayAfter(int attempts) {
                return Duration.ofSeconds(10);
            }

            @Override
            public boolean critical() {
                return true;
            }

            @Override
            public String describe(Object event) {
                return "key=1";
            }
        };
        PublicationRetryPolicy nonCriticalPolicy = new PublicationRetryPolicy() {
            @Override
            public Class<?> eventType() {
                return NormalEvent.class;
            }

            @Override
            public int maxAttempts() {
                return 2;
            }

            @Override
            public Duration delayAfter(int attempts) {
                return Duration.ofSeconds(10);
            }
        };
        PublicationRetryPolicies policies = new PublicationRetryPolicies(List.of(criticalPolicy, nonCriticalPolicy));

        UUID idCritical = UUID.randomUUID();
        UUID idNormal = UUID.randomUUID();
        EventPublication duePub = publication(UUID.randomUUID(), new NormalEvent(), 1, NOW.minusSeconds(60));
        EventPublication waitPub = publication(UUID.randomUUID(), new NormalEvent(), 1, NOW.minusSeconds(1));
        EventPublication exhaustedCritical = publication(idCritical, new CriticalEvent(), 2, NOW.minusSeconds(60));
        EventPublication exhaustedNormal = publication(idNormal, new NormalEvent(), 2, NOW.minusSeconds(60));

        doAnswer(inv -> {
            ResubmissionOptions options = inv.getArgument(0);
            assertThat(options.getFilter().test(duePub)).isTrue();
            assertThat(options.getFilter().test(waitPub)).isFalse();
            assertThat(options.getFilter().test(exhaustedCritical)).isFalse();
            assertThat(options.getFilter().test(exhaustedNormal)).isFalse();
            return null;
        }).when(failed).resubmit(any(ResubmissionOptions.class));

        FailedPublicationResubmitter resubmitter = new FailedPublicationResubmitter(
                failed, publications, policies, meters, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(resubmitter.name()).isEqualTo("jobs.publication-resubmitter");
        assertThat(resubmitter.interval()).isEqualTo(Duration.ofSeconds(60));

        resubmitter.run();

        verify(publications).deletePublications(List.of(idCritical, idNormal));
        assertThat(meters.find("outbox.publication.gave_up").tag("event", "CriticalEvent").counter().count())
                .isEqualTo(1.0);
        assertThat(meters.find("outbox.publication.gave_up").tag("event", "NormalEvent").counter().count())
                .isEqualTo(1.0);
    }

    @Test
    void runSkipsDeletionWhenNothingExhausted() {
        FailedEventPublications failed = mock(FailedEventPublications.class);
        EventPublicationRepository publications = mock(EventPublicationRepository.class);
        PublicationRetryPolicies policies = new PublicationRetryPolicies(List.of());
        FailedPublicationResubmitter resubmitter = new FailedPublicationResubmitter(
                failed, publications, policies, new SimpleMeterRegistry());

        resubmitter.run();

        verify(publications, never()).deletePublications(any());
    }

    private static EventPublication publication(UUID id, Object event, int attempts, Instant lastAttempt) {
        EventPublication pub = mock(EventPublication.class);
        when(pub.getIdentifier()).thenReturn(id);
        when(pub.getEvent()).thenReturn(event);
        when(pub.getCompletionAttempts()).thenReturn(attempts);
        when(pub.getPublicationDate()).thenReturn(lastAttempt);
        when(pub.getLastResubmissionDate()).thenReturn(lastAttempt);
        return pub;
    }

    private static final class CriticalEvent {}

    private static final class NormalEvent {}
}
