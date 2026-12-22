package com.flowcortex.workflow.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.shared.web.ConflictException;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReviewTaskTest {

    private static final Instant NOW = Instant.parse("2026-06-01T10:00:00Z");
    private static final Instant EXPIRES = NOW.plusSeconds(3600);

    @Test
    void constructorsAndGettersExposeState() {
        assertThat(new ReviewTask().getId()).isNull();

        UUID id = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        ReviewTask task = new ReviewTask(id, runId, stepId, "qa", "orig", NOW, EXPIRES,
                ReviewTask.QUESTIONS_READY, "[]");

        assertThat(task.getId()).isEqualTo(id);
        assertThat(task.getRunId()).isEqualTo(runId);
        assertThat(task.getRunStepId()).isEqualTo(stepId);
        assertThat(task.getReviewType()).isEqualTo("qa");
        assertThat(task.getStatus()).isEqualTo(ReviewTaskStatus.PENDING);
        assertThat(task.getOriginalPayload()).isEqualTo("orig");
        assertThat(task.getReviewedPayload()).isNull();
        assertThat(task.getReviewedBy()).isNull();
        assertThat(task.getReviewedAt()).isNull();
        assertThat(task.getCreatedAt()).isEqualTo(NOW);
        assertThat(task.getExpiresAt()).isEqualTo(EXPIRES);
        assertThat(task.getQuestionsState()).isEqualTo(ReviewTask.QUESTIONS_READY);
        assertThat(task.getQuestions()).isEqualTo("[]");
        assertThat(task.getAnswers()).isNull();
        assertThat(task.getDecisionKey()).isNull();
        assertThat(task.getVersion()).isNull();
        assertThat(task.getCurrentRevisionId()).isNull();
        assertThat(task.getApprovedRevisionId()).isNull();
    }

    @Test
    void attachAndApproveRevisionValidateVersionCurrentRevisionAndStatus() throws Exception {
        UUID reviewer = UUID.randomUUID();
        UUID rev1 = UUID.randomUUID();
        UUID rev2 = UUID.randomUUID();
        ReviewTask task = new ReviewTask(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "script", "draft", NOW, EXPIRES, null);

        assertThatThrownBy(() -> task.approveRevision(reviewer, rev1, 0L, NOW))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> task.attachRevision(rev1, 1L))
                .isInstanceOf(ConflictException.class);

        task.attachRevision(rev1, 0L);
        assertThat(task.getCurrentRevisionId()).isEqualTo(rev1);

        Field versionField = ReviewTask.class.getDeclaredField("version");
        versionField.setAccessible(true);
        versionField.set(task, 2L);

        assertThatThrownBy(() -> task.approveRevision(reviewer, rev2, 2L, NOW))
                .isInstanceOf(ConflictException.class);

        task.approveRevision(reviewer, rev1, 2L, "dk-1", NOW.plusSeconds(10));
        assertThat(task.getStatus()).isEqualTo(ReviewTaskStatus.APPROVED);
        assertThat(task.getReviewedBy()).isEqualTo(reviewer);
        assertThat(task.getApprovedRevisionId()).isEqualTo(rev1);
        assertThat(task.getDecisionKey()).isEqualTo("dk-1");
        assertThat(task.getReviewedAt()).isEqualTo(NOW.plusSeconds(10));

        assertThatThrownBy(() -> task.attachRevision(rev2, 2L))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void approveAnswerRejectAndReopenEnforceLifecycle() {
        UUID reviewer = UUID.randomUUID();
        ReviewTask approved = new ReviewTask(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "script", "orig", NOW, EXPIRES, null);

        assertThatThrownBy(() -> approved.reopen(EXPIRES.plusSeconds(60)))
                .isInstanceOf(IllegalStateException.class);

        approved.approve(reviewer, "updated", NOW.plusSeconds(5));
        assertThat(approved.getStatus()).isEqualTo(ReviewTaskStatus.APPROVED);
        assertThat(approved.getReviewedPayload()).isEqualTo("updated");

        Instant newExpiry = EXPIRES.plusSeconds(600);
        approved.reopen(newExpiry);
        assertThat(approved.getStatus()).isEqualTo(ReviewTaskStatus.PENDING);
        assertThat(approved.getReviewedBy()).isNull();
        assertThat(approved.getReviewedAt()).isNull();
        assertThat(approved.getApprovedRevisionId()).isNull();
        assertThat(approved.getDecisionKey()).isNull();
        assertThat(approved.getExpiresAt()).isEqualTo(newExpiry);

        approved.answer(reviewer, "{\"a\":1}", "compiled", "dk-ans", NOW.plusSeconds(20));
        assertThat(approved.getStatus()).isEqualTo(ReviewTaskStatus.APPROVED);
        assertThat(approved.getAnswers()).isEqualTo("{\"a\":1}");
        assertThat(approved.getReviewedPayload()).isEqualTo("compiled");
        assertThat(approved.getDecisionKey()).isEqualTo("dk-ans");

        ReviewTask rejected = new ReviewTask(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "script", "orig", NOW, EXPIRES, null);
        rejected.reject(reviewer, NOW.plusSeconds(3));
        assertThat(rejected.getStatus()).isEqualTo(ReviewTaskStatus.REJECTED);
        assertThatThrownBy(() -> rejected.reject(reviewer, "dk", NOW.plusSeconds(4)))
                .isInstanceOf(ConflictException.class);
    }
}
