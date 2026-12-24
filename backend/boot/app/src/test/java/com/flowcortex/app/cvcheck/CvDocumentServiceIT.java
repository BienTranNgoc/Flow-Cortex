package com.flowcortex.app.cvcheck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.app.workflow.AbstractWorkflowModuleIT;
import com.flowcortex.cvcheck.application.CvDocumentContent.CvItem;
import com.flowcortex.cvcheck.application.CvDocumentContent.CvSection;
import com.flowcortex.cvcheck.application.CvDocumentService;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvDocumentView;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvVersionSummary;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The CV document service against PostgreSQL, with a clock the test moves. */
@Testcontainers
@SpringBootTest(properties = "flowcortex.workflow.reaper-interval-ms=3600000")
@Import(CvDocumentServiceIT.MovableClock.class)
class CvDocumentServiceIT extends AbstractWorkflowModuleIT {

    private static final String REPORT = "{\"overallScore\":70,\"rewrittenBullets\":[{\"section\":\"Experience\","
            + "\"original\":\"Built APIs\",\"improved\":\"Built 12 APIs\",\"reason\":\"measurable\"}]}";
    private static final String CV = "Nguyen Van An\nEXPERIENCE\n- Built APIs";
    /** Unset, the clock is the real one, so the application starts on real time. */
    private static final AtomicReference<Instant> NOW = new AtomicReference<>();

    @TestConfiguration
    static class MovableClock {

        @Bean
        @Primary
        Clock movableClock() {
            return new Clock() {
                @Override
                public ZoneId getZone() {
                    return ZoneOffset.UTC;
                }

                @Override
                public Clock withZone(ZoneId zone) {
                    return Clock.fixed(instant(), zone);
                }

                @Override
                public Instant instant() {
                    Instant set = NOW.get();
                    return set == null ? Instant.now() : set;
                }
            };
        }
    }

    @Autowired
    private CvDocumentService documents;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID member;

    @BeforeEach
    void newMember() {
        NOW.set(Instant.now());
        member = newUser("cv-doc").id();
    }

    private static void advance(Duration time) {
        NOW.updateAndGet(now -> now.plus(time));
    }

    private static List<CvSection> content(String text) {
        return List.of(new CvSection("s1", "EXPERIENCE", "EXPERIENCE", List.of(new CvItem("i1", true, text))));
    }

    private CvDocumentView open(UUID runId) {
        return documents.open(member, runId, "cv.pdf", REPORT, CV).document();
    }

    private CvDocumentView save(CvDocumentView document, String text, String keep) {
        return documents.save(member, document.id(), document.revision(), content(text), List.of(), keep);
    }

    private List<String> reasons(UUID id) {
        return documents.versions(member, id).stream().map(CvVersionSummary::reason).toList();
    }

    private int rows(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private int versionRows(UUID documentId) {
        return jdbc.queryForObject("SELECT count(*) FROM cv_document_version WHERE document_id = ?", Integer.class,
                documentId);
    }

    @Test
    void openingTwiceInParallelMakesOneDocumentWithOneVersion() {
        UUID run = UUID.randomUUID();

        var first = CompletableFuture.supplyAsync(() -> documents.open(member, run, "cv.pdf", REPORT, CV));
        var second = CompletableFuture.supplyAsync(() -> documents.open(member, run, "cv.pdf", REPORT, CV));

        assertThat(first.join().document().id()).isEqualTo(second.join().document().id());
        assertThat(List.of(first.join().created(), second.join().created())).containsExactlyInAnyOrder(true, false);
        assertThat(documents.list(member, run)).hasSize(1);
        assertThat(reasons(first.join().document().id())).containsExactly("OPENED");
        assertThat(first.join().document().suggestions().getFirst().places()).hasSize(1);
        assertThat(first.join().document().suggestions().getFirst().unsupportedNumbers()).containsExactly("12");
    }

    @Test
    void ofTwoParallelSavesWithOneRevisionExactlyOneIsStored() {
        CvDocumentView document = open(UUID.randomUUID());

        var first = CompletableFuture.supplyAsync(() -> save(document, "first", null));
        var second = CompletableFuture.supplyAsync(() -> save(document, "second", null));
        List<Throwable> refusals = Stream.of(first, second)
                .map(save -> save.handle((view, error) -> error).join()).filter(Objects::nonNull).toList();

        assertThat(refusals).singleElement()
                .satisfies(error -> assertThat(error.getCause()).hasMessageContaining("cv-document-changed"));
        assertThat(documents.read(member, document.id()).revision()).isEqualTo(2);
    }

    @Test
    void keepsTheReplacedContentOnlyEveryFiveMinutesOrWhenAsked() {
        CvDocumentView document = open(UUID.randomUUID());

        advance(Duration.ofMinutes(4));
        document = save(document, "one", null);
        assertThat(reasons(document.id())).containsExactly("OPENED");

        advance(Duration.ofMinutes(1));
        document = save(document, "two", null);
        assertThat(reasons(document.id())).containsExactly("AUTO", "OPENED");

        document = save(document, "three", "BEFORE_APPLY_ALL");
        assertThat(reasons(document.id())).containsExactly("BEFORE_APPLY_ALL", "AUTO", "OPENED");
        assertThat(document.revision()).isEqualTo(4);
    }

    @Test
    void neverStoresContentEqualToTheNewestVersionAndKeepsConflictsAside() {
        CvDocumentView document = open(UUID.randomUUID());

        documents.keepConflict(member, document.id(), content("mine"), List.of());
        documents.keepConflict(member, document.id(), content("mine"), List.of());

        assertThat(reasons(document.id())).containsExactly("CONFLICT", "OPENED");
        assertThat(documents.read(member, document.id()).revision()).isEqualTo(1);
    }

    @Test
    void keepsTheOpeningVersionAndTheNineteenNewest() {
        CvDocumentView document = open(UUID.randomUUID());

        for (int i = 0; i < 25; i++) {
            document = save(document, "text " + i, "BEFORE_OVERWRITE");
        }

        List<CvVersionSummary> versions = documents.versions(member, document.id());
        assertThat(versions).hasSize(20);
        assertThat(versions.getLast().reason()).isEqualTo("OPENED");
        assertThat(versions.getFirst().revision()).isEqualTo(25);
    }

    @Test
    void restoresAVersionAtANewRevisionAndRefusesAStaleOne() {
        CvDocumentView opened = open(UUID.randomUUID());
        long opening = documents.versions(member, opened.id()).getFirst().id();
        CvDocumentView changed = save(opened, "changed", null);

        assertThatThrownBy(() -> documents.restore(member, opened.id(), opening, 1))
                .hasMessageContaining("cv-document-changed");
        CvDocumentView restored = documents.restore(member, opened.id(), opening, changed.revision());

        assertThat(restored.sections()).isEqualTo(opened.sections());
        assertThat(restored.revision()).isEqualTo(3);
        assertThat(reasons(opened.id())).containsExactly("BEFORE_RESTORE", "OPENED");
    }

    @Test
    void deletionLeavesNoRowAndTouchesNoOtherMember() {
        CvDocumentView document = open(UUID.randomUUID());
        CvDocumentView second = open(UUID.randomUUID());
        UUID other = newUser("cv-doc-other").id();
        documents.open(other, UUID.randomUUID(), "cv.pdf", REPORT, CV);
        assertThatThrownBy(() -> documents.read(other, document.id())).hasMessageContaining("cv-document-not-found");
        assertThatThrownBy(() -> documents.delete(other, document.id()))
                .hasMessageContaining("cv-document-not-found");
        int before = rows("cv_document_version");

        documents.delete(member, document.id());
        assertThat(rows("cv_document_version")).isEqualTo(before - 1);
        assertThat(versionRows(second.id())).isEqualTo(1);
        documents.deleteAll(member);

        assertThat(versionRows(second.id())).isZero();
        assertThat(documents.list(member, null)).isEmpty();
        assertThat(documents.list(other, null)).hasSize(1);
    }
}
