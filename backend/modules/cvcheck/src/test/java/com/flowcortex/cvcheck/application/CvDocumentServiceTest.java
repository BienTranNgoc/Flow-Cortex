package com.flowcortex.cvcheck.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.cvcheck.application.CvDocumentViews.CvDocumentView;
import com.flowcortex.cvcheck.infrastructure.CvDocumentRepository;
import com.flowcortex.cvcheck.infrastructure.CvDocumentRepository.DocumentRow;
import com.flowcortex.cvcheck.infrastructure.CvDocumentRepository.VersionRow;
import com.flowcortex.shared.ratelimit.InMemoryRateLimitStore;
import com.flowcortex.shared.ratelimit.RateLimitTelemetry;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class CvDocumentServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-27T20:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final CvDocumentRepository repository = mock(CvDocumentRepository.class);
    private final UUID member = UUID.randomUUID();
    private final UUID id = UUID.randomUUID();
    private RateLimiters limiters;

    private CvDocumentService service(boolean enabled) {
        CvStudioProperties studio = new CvStudioProperties(enabled, 120);
        CvCheckProperties check = new CvCheckProperties(false, 6, 1, 1, 1, false);
        limiters = new RateLimiters(
                List.of(CvCheckConfig.definition(check), CvCheckConfig.studioDefinition(studio)),
                new InMemoryRateLimitStore(clock), new RateLimitTelemetry(new SimpleMeterRegistry(), clock));
        return new CvDocumentService(studio, limiters, repository, new ObjectMapper(), clock);
    }

    private DocumentRow row(int revision) {
        return new DocumentRow(id, UUID.randomUUID(), "cv.pdf", "{\"sections\":[],\"states\":[]}", "[]", revision,
                NOW, NOW);
    }

    @Test
    void theSwitchStopsEverythingButDeletion() {
        CvDocumentService service = service(false);
        when(repository.delete(member, id)).thenReturn(true);

        assertThatThrownBy(service::requireEnabled).hasMessageContaining("cv-studio-disabled");
        assertThatCode(() -> service.delete(member, id)).doesNotThrowAnyException();
        assertThatCode(() -> service.deleteAll(member)).doesNotThrowAnyException();
        verify(repository).deleteAll(member);
    }

    @Test
    void savingOncePerSecondForAMinuteStaysWithinItsOwnBudget() {
        CvDocumentService service = service(true);

        assertThatCode(() -> {
            for (int i = 0; i < 60; i++) {
                service.acquireMinute(member);
            }
        }).doesNotThrowAnyException();
        assertThatThrownBy(() -> {
            for (int i = 0; i < 100; i++) {
                service.acquireMinute(member);
            }
        }).hasMessageContaining("cv-check-rate-limited");
        // The CV check's own budget of 6 a minute is still whole.
        RateLimiter check = limiters.named(CvCheckConfig.MEMBER_MINUTE);
        for (int i = 0; i < 6; i++) {
            assertThat(check.tryAcquire(member.toString())).isEmpty();
        }
        assertThat(check.tryAcquire(member.toString())).isPresent();
    }

    @Test
    void aSaveReadsOnlyTheNewestVersion() {
        when(repository.lock(member, id)).thenReturn(Optional.of(row(1)));
        when(repository.find(member, id)).thenReturn(Optional.of(row(2)));
        VersionRow held = new VersionRow(1, 1, "OPENED", "{\"sections\":[],\"states\":[]}", NOW);
        when(repository.newestVersion(id)).thenReturn(Optional.of(held));

        service(true).save(member, id, 1, List.of(), List.of(), "BEFORE_APPLY_ALL");

        verify(repository, atLeastOnce()).newestVersion(id);
        verify(repository, never()).versions(any());
    }

    @Test
    void aStaleSaveAnswersTheCurrentDocumentAndStoresNothing() {
        when(repository.lock(member, id)).thenReturn(Optional.of(row(4)));

        assertThatThrownBy(() -> service(true).save(member, id, 3, List.of(), List.of(), null))
                .isInstanceOfSatisfying(CvCheckProblem.class, problem -> {
                    assertThat(problem.getReason()).isEqualTo("cv-document-changed");
                    assertThat(((CvDocumentView) problem.getBody().getProperties().get("document")).revision())
                            .isEqualTo(4);
                });
        verify(repository, never()).update(any(), any(), any(), anyInt(), any());
        verify(repository, never()).addVersion(any(), anyInt(), any(), any(), any());
    }

    @Test
    void aDocumentOfAnotherMemberAnswersLikeAMissingOne() {
        CvDocumentService service = service(true);

        assertThatThrownBy(() -> service.read(member, id)).hasMessageContaining("cv-document-not-found");
        assertThatThrownBy(() -> service.save(member, id, 1, List.of(), List.of(), null))
                .hasMessageContaining("cv-document-not-found");
        assertThatThrownBy(() -> service.restore(member, id, 1, 1)).hasMessageContaining("cv-document-not-found");
        assertThatThrownBy(() -> service.versions(member, id)).hasMessageContaining("cv-document-not-found");
        assertThatThrownBy(() -> service.delete(member, id)).hasMessageContaining("cv-document-not-found");
    }

    @Test
    void refusesAnUnknownReasonForKeepingAVersion() {
        when(repository.lock(member, id)).thenReturn(Optional.of(row(1)));

        assertThatThrownBy(() -> service(true).save(member, id, 1, List.of(), List.of(), "OPENED"))
                .hasMessageContaining("cv-document-invalid");
    }

    @Test
    void aRunWhoseOutputIsNotAReportHoldsNoCv() {
        CvDocumentService service = service(true);

        for (String output : List.of("plain text", "[]", "{\"jobs\":[]}")) {
            assertThatThrownBy(() -> service.open(member, id, "t", output, "cv"))
                    .hasMessageContaining("cv-run-not-found");
        }
    }

    @Test
    void refusesATextThatSplitsPastTheLimitsInsteadOfCuttingIt() {
        assertThatThrownBy(() -> service(true).open(member, id, "t", "{\"overallScore\":1}", "A.\n".repeat(1_001)))
                .hasMessageContaining("cv-too-long");
        verify(repository, never()).insert(any(), any(), any(), any(), any(), any(), any());
    }
}
