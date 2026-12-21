package com.flowcortex.workflow.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.api.WorkflowVisibility;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DomainEntitiesAndKeysTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    @Test
    void adVideoInputAppliesDefaultsAndCopiesForRun() {
        assertThat(new AdVideoInput().getRunId()).isNull();

        UUID run1 = UUID.randomUUID();
        UUID run2 = UUID.randomUUID();
        AdVideoInput shortCtor = new AdVideoInput(run1, "Shoes", "Desc", "Buy", "$10", "50%", "9:16", NOW);
        assertThat(shortCtor.getRunId()).isEqualTo(run1);

        AdVideoInput blankDefaults = new AdVideoInput(run1, "Shoes", "Desc", null, null, null, "9:16",
                "   ", 0, "", "mc-1", "bg-1", "original note", NOW);
        AdVideoInput nullDefaults = new AdVideoInput(run1, "Shoes", "Desc", null, null, null, "9:16",
                null, -2, null, null, null, null, NOW);
        AdVideoInput custom = new AdVideoInput(run1, "Shoes", "Desc", "Buy", "$10", "Sale", "16:9",
                "custom-v2", 3, "female", "mc-2", "bg-2", "note", NOW);

        assertThat(blankDefaults.copyForRun(run2, "override", NOW.plusSeconds(5)).getRunId()).isEqualTo(run2);
        assertThat(nullDefaults.copyForRun(run2, null, NOW.plusSeconds(6)).getRunId()).isEqualTo(run2);
        assertThat(custom.copyForRun(run2, null, NOW.plusSeconds(7)).getRunId()).isEqualTo(run2);
    }

    @Test
    void batchRunAndBatchRunRowExposeFields() {
        assertThat(new BatchRun().getId()).isNull();
        assertThat(new BatchRunRow().getId()).isNull();

        UUID id = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID wf = UUID.randomUUID();
        UUID parent = UUID.randomUUID();
        BatchRun batch = new BatchRun(id, owner, wf, parent, "Batch A", (short) 4, true, 10, NOW);
        assertThat(batch.getId()).isEqualTo(id);
        assertThat(batch.getOwnerId()).isEqualTo(owner);
        assertThat(batch.getWorkflowId()).isEqualTo(wf);
        assertThat(batch.getParentBatchId()).isEqualTo(parent);
        assertThat(batch.getName()).isEqualTo("Batch A");
        assertThat(batch.getConcurrency()).isEqualTo((short) 4);
        assertThat(batch.isAcknowledgeCost()).isTrue();
        assertThat(batch.getStatus()).isEqualTo(BatchRun.RUNNING);
        assertThat(batch.getPauseReason()).isNull();
        assertThat(batch.getCancelReason()).isNull();
        assertThat(batch.getTotalRows()).isEqualTo(10);
        assertThat(batch.getCreatedAt()).isEqualTo(NOW);
        assertThat(batch.getFinishedAt()).isNull();
        assertThat(batch.getDispatchedAt()).isNull();

        UUID rowId = UUID.randomUUID();
        BatchRunRow row = new BatchRunRow(rowId, id, 0, 2, "input-text");
        assertThat(row.getId()).isEqualTo(rowId);
        assertThat(row.getBatchId()).isEqualTo(id);
        assertThat(row.getRowIndex()).isZero();
        assertThat(row.getSourceRowIndex()).isEqualTo(2);
        assertThat(row.getInput()).isEqualTo("input-text");
        assertThat(row.getStatus()).isEqualTo(BatchRunRow.PENDING);
        assertThat(row.getRunId()).isNull();
        assertThat(row.getStartFailures()).isZero();
        assertThat(row.isStopRequested()).isFalse();
        assertThat(row.getErrorCode()).isNull();
        assertThat(row.getErrorMessage()).isNull();
        assertThat(row.getClaimedAt()).isNull();
        assertThat(row.getStartedAt()).isNull();
        assertThat(row.getFinishedAt()).isNull();
    }

    @Test
    void workflowReportAndModerationActionAndVisibilityAudit() {
        UUID reviewer = UUID.randomUUID();
        WorkflowReport report = new WorkflowReport();
        report.review("resolved", "hidden", reviewer, NOW, "first note");
        assertThat(report.getStatus()).isEqualTo("resolved");
        assertThat(report.getResolution()).isEqualTo("hidden");
        assertThat(report.getReviewerId()).isEqualTo(reviewer);
        assertThat(report.getReviewedAt()).isEqualTo(NOW);
        assertThat(report.getInternalNote()).isEqualTo("first note");
        assertThat(report.getId()).isNull();
        assertThat(report.getWorkflowId()).isNull();
        assertThat(report.getReporterId()).isNull();
        assertThat(report.getReason()).isNull();
        assertThat(report.getDetails()).isNull();
        assertThat(report.getCreatedAt()).isNull();

        report.review("dismissed", "none", reviewer, NOW.plusSeconds(10), null);
        assertThat(report.getInternalNote()).isEqualTo("first note");

        assertThat(new WorkflowModerationAction().getId()).isNull();
        UUID actId = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        UUID repId = UUID.randomUUID();
        UUID modId = UUID.randomUUID();
        WorkflowModerationAction action = new WorkflowModerationAction(actId, wfId, repId, "report", "hide",
                modId, "spam", "note", WorkflowModerationStatus.HIDDEN, NOW);
        assertThat(action.getId()).isEqualTo(actId);
        assertThat(action.getWorkflowId()).isEqualTo(wfId);
        assertThat(action.getReportId()).isEqualTo(repId);
        assertThat(action.getSource()).isEqualTo("report");
        assertThat(action.getAction()).isEqualTo("hide");
        assertThat(action.getModeratorId()).isEqualTo(modId);
        assertThat(action.getReason()).isEqualTo("spam");
        assertThat(action.getInternalNote()).isEqualTo("note");
        assertThat(action.getModerationStatus()).isEqualTo(WorkflowModerationStatus.HIDDEN);
        assertThat(action.getCreatedAt()).isEqualTo(NOW);

        assertThat(new WorkflowVisibilityAuditEntry().getId()).isNull();
        WorkflowVisibilityAuditEntry audit = new WorkflowVisibilityAuditEntry(actId, wfId, modId,
                WorkflowVisibility.PRIVATE, WorkflowVisibility.PUBLIC, VisibilityChangeTrigger.OWNER,
                "10.0.0.0/24", "UA", NOW);
        assertThat(audit.getId()).isEqualTo(actId);
        assertThat(audit.getWorkflowId()).isEqualTo(wfId);
        assertThat(audit.getChangedBy()).isEqualTo(modId);
        assertThat(audit.getFromVisibility()).isEqualTo(WorkflowVisibility.PRIVATE);
        assertThat(audit.getToVisibility()).isEqualTo(WorkflowVisibility.PUBLIC);
        assertThat(audit.getTriggeredBy()).isEqualTo(VisibilityChangeTrigger.OWNER);
        assertThat(audit.getNetwork()).isEqualTo("10.0.0.0/24");
        assertThat(audit.getUserAgent()).isEqualTo("UA");
        assertThat(audit.getCreatedAt()).isEqualTo(NOW);
    }

    @Test
    void dataEntryImportReviewVersionsAndRevisions() {
        assertThat(new WorkflowDataEntry().getId()).isNull();
        UUID id = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        WorkflowDataEntry entry = new WorkflowDataEntry(id, wfId, "cfg", "json", "{}", 2, NOW);
        entry.replace("{\"a\":1}", "object", 7, NOW.plusSeconds(5));
        assertThat(entry.getDataType()).isEqualTo("object");
        entry.replace("{\"a\":2}", null, 7, NOW.plusSeconds(10));
        assertThat(entry.getId()).isEqualTo(id);
        assertThat(entry.getWorkflowId()).isEqualTo(wfId);
        assertThat(entry.getKey()).isEqualTo("cfg");
        assertThat(entry.getDataType()).isEqualTo("object");
        assertThat(entry.getValue()).isEqualTo("{\"a\":2}");
        assertThat(entry.getSizeBytes()).isEqualTo(7);
        assertThat(entry.getCreatedAt()).isEqualTo(NOW);
        assertThat(entry.getUpdatedAt()).isEqualTo(NOW.plusSeconds(10));

        assertThat(new WorkflowImportReview().getToken()).isNull();
        UUID userId = UUID.randomUUID();
        WorkflowImportReview imp = new WorkflowImportReview(id, userId, "{}", "[]", true, 128,
                NOW, NOW.plusSeconds(60));
        assertThat(imp.getToken()).isEqualTo(id);
        assertThat(imp.getUserId()).isEqualTo(userId);
        assertThat(imp.getArtifact()).isEqualTo("{}");
        assertThat(imp.getReview()).isEqualTo("[]");
        assertThat(imp.isOutbound()).isTrue();
        assertThat(imp.getArtifactBytes()).isEqualTo(128);
        assertThat(imp.getCreatedAt()).isEqualTo(NOW);
        assertThat(imp.getExpiresAt()).isEqualTo(NOW.plusSeconds(60));
        imp.markImported(wfId, NOW.plusSeconds(15));
        assertThat(imp.getWorkflowId()).isEqualTo(wfId);
        assertThat(imp.getImportedAt()).isEqualTo(NOW.plusSeconds(15));
        assertThat(imp.getArtifact()).isNull();
        assertThat(imp.getReview()).isNull();

        assertThat(new WorkflowVersion().getId()).isNull();
        WorkflowVersion ver = new WorkflowVersion(id, wfId, 2, "init", WorkflowVersionSource.MANUAL,
                1, "{}", userId, NOW);
        assertThat(ver.isReleased()).isFalse();
        ver.rename("updated");
        ver.release(NOW.plusSeconds(5));
        ver.release(NOW.plusSeconds(10));
        assertThat(ver.getId()).isEqualTo(id);
        assertThat(ver.getWorkflowId()).isEqualTo(wfId);
        assertThat(ver.getVersion()).isEqualTo(2);
        assertThat(ver.getChangelog()).isEqualTo("updated");
        assertThat(ver.getSource()).isEqualTo(WorkflowVersionSource.MANUAL);
        assertThat(ver.getRestoredFromVersion()).isEqualTo(1);
        assertThat(ver.getSnapshot()).isEqualTo("{}");
        assertThat(ver.getPublishedBy()).isEqualTo(userId);
        assertThat(ver.getPublishedAt()).isEqualTo(NOW);
        assertThat(ver.getReleasedAt()).isEqualTo(NOW.plusSeconds(5));
        assertThat(ver.isReleased()).isTrue();

        assertThat(new RunStepOutputVersion().getId()).isNull();
        RunStepOutputVersion outVer = new RunStepOutputVersion(id, wfId, 1, "{}", NOW);
        assertThat(outVer.getId()).isEqualTo(id);
        assertThat(outVer.getRunStepId()).isEqualTo(wfId);
        assertThat(outVer.getVersion()).isEqualTo(1);
        assertThat(outVer.getContent()).isEqualTo("{}");
        assertThat(outVer.getCreatedAt()).isEqualTo(NOW);

        assertThat(new ScriptRevision().getId()).isNull();
        ScriptRevision rev = new ScriptRevision(id, wfId, userId, 1, "script", userId, NOW);
        assertThat(rev.getId()).isEqualTo(id);
        assertThat(rev.getRunId()).isEqualTo(wfId);
        assertThat(rev.getReviewTaskId()).isEqualTo(userId);
        assertThat(rev.getRevisionNumber()).isEqualTo(1);
        assertThat(rev.getContent()).isEqualTo("script");
        assertThat(rev.getCreatedBy()).isEqualTo(userId);
        assertThat(rev.getCreatedAt()).isEqualTo(NOW);
    }

    @Test
    void readOnlyEntitiesReviewsSchedulesPeaksAndBookmarks() throws Exception {
        UUID id = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        ScheduleFire fire = new ScheduleFire();
        assertThat(fire.getId()).isNull();
        assertThat(fire.getOwnerId()).isNull();
        assertThat(fire.getWorkflowId()).isNull();
        assertThat(fire.getScheduleId()).isNull();
        assertThat(fire.getTrigger()).isNull();
        assertThat(fire.getScheduledAt()).isNull();
        assertThat(fire.getStatus()).isNull();
        assertThat(fire.getRequestKey()).isNull();
        assertThat(fire.getErrorCode()).isNull();
        assertThat(fire.getErrorKey()).isNull();
        assertThat(fire.getErrorArgs()).isNull();
        assertThat(fire.getCreatedAt()).isNull();

        WorkflowSchedule sched = new WorkflowSchedule();
        assertThat(sched.isActive()).isFalse();
        Field statusField = WorkflowSchedule.class.getDeclaredField("status");
        statusField.setAccessible(true);
        statusField.set(sched, WorkflowSchedule.ACTIVE);
        assertThat(sched.isActive()).isTrue();
        assertThat(sched.getId()).isNull();
        assertThat(sched.getOwnerId()).isNull();
        assertThat(sched.getWorkflowId()).isNull();
        assertThat(sched.getFrequency()).isNull();
        assertThat(sched.getDayOfWeek()).isNull();
        assertThat(sched.getDayOfMonth()).isNull();
        assertThat(sched.getLocalTime()).isNull();
        assertThat(sched.getTimeZone()).isNull();
        assertThat(sched.getStatus()).isEqualTo(WorkflowSchedule.ACTIVE);
        assertThat(sched.getPausedAt()).isNull();
        assertThat(sched.getNextRunAt()).isNull();
        assertThat(sched.getPauseReason()).isNull();
        assertThat(sched.getInput()).isNull();
        assertThat(sched.isAcknowledgeCost()).isFalse();
        assertThat(sched.getCreatedAt()).isNull();
        assertThat(sched.getUpdatedAt()).isNull();

        WorkflowAccessLogEntry accessLog = new WorkflowAccessLogEntry();
        assertThat(accessLog.getId()).isNull();
        assertThat(accessLog.getWorkflowId()).isNull();
        assertThat(accessLog.getAccessedBy()).isNull();
        assertThat(accessLog.getNetwork()).isNull();
        assertThat(accessLog.getUserAgent()).isNull();
        assertThat(accessLog.getCreatedAt()).isNull();

        WorkflowVersionPin pin = new WorkflowVersionPin();
        assertThat(pin.getUserId()).isNull();
        assertThat(pin.getWorkflowId()).isNull();
        assertThat(pin.getPinnedVersion()).isZero();
        assertThat(pin.getReason()).isNull();
        assertThat(pin.getPinnedAt()).isNull();
        WorkflowVersionPinId pinId = new WorkflowVersionPinId(userId, wfId);
        assertThat(pinId.userId()).isEqualTo(userId);
        assertThat(pinId.workflowId()).isEqualTo(wfId);

        assertThat(new WorkflowBookmark().getUserId()).isNull();
        WorkflowBookmark bookmark = new WorkflowBookmark(userId, wfId, NOW);
        assertThat(bookmark.getUserId()).isEqualTo(userId);
        assertThat(bookmark.getWorkflowId()).isEqualTo(wfId);
        assertThat(bookmark.getCreatedAt()).isEqualTo(NOW);

        assertThat(new WorkflowLinkGrant().getWorkflowId()).isNull();
        WorkflowLinkGrant grant = new WorkflowLinkGrant(wfId, userId, NOW);
        assertThat(grant.getWorkflowId()).isEqualTo(wfId);
        assertThat(grant.getUserId()).isEqualTo(userId);
        assertThat(grant.getCreatedAt()).isEqualTo(NOW);

        assertThat(new RunStepAudioPeaks().getRunStepId()).isNull();
        RunStepAudioPeaks peaks = new RunStepAudioPeaks(id, (short) 1, "audio.wav", "[0.1,0.2]", NOW);
        assertThat(peaks.getRunStepId()).isEqualTo(id);
        assertThat(peaks.getAttempt()).isEqualTo((short) 1);
        assertThat(peaks.getOutputName()).isEqualTo("audio.wav");
        assertThat(peaks.getPeaks()).isEqualTo("[0.1,0.2]");
        assertThat(peaks.getComputedAt()).isEqualTo(NOW);

        WorkflowReview review = WorkflowReview.create(id, wfId, userId, 4, "good", NOW);
        review.replace(5, "great", NOW.plusSeconds(5));
        assertThat(review.getId()).isEqualTo(id);
        assertThat(review.getWorkflowId()).isEqualTo(wfId);
        assertThat(review.getUserId()).isEqualTo(userId);
        assertThat(review.getRating()).isEqualTo(5);
        assertThat(review.getBody()).isEqualTo("great");
        assertThat(review.getHelpfulCount()).isZero();
        assertThat(review.getCreatedAt()).isEqualTo(NOW);
        assertThat(review.getUpdatedAt()).isEqualTo(NOW.plusSeconds(5));

        assertThat(new WorkflowReviewImage().getId()).isNull();
        WorkflowReviewImage img = new WorkflowReviewImage(id, wfId, 0, "bkt", "key", "image/png", 100L, NOW);
        img.moveTo(2);
        assertThat(img.getId()).isEqualTo(id);
        assertThat(img.getReviewId()).isEqualTo(wfId);
        assertThat(img.getPosition()).isEqualTo(2);
        assertThat(img.getBucket()).isEqualTo("bkt");
        assertThat(img.getObjectKey()).isEqualTo("key");
        assertThat(img.getContentType()).isEqualTo("image/png");
        assertThat(img.getSizeBytes()).isEqualTo(100L);
        assertThat(img.getCreatedAt()).isEqualTo(NOW);

        WorkflowReviewHelpful helpful = new WorkflowReviewHelpful();
        assertThat(helpful.getReviewId()).isNull();
        assertThat(helpful.getUserId()).isNull();
        assertThat(helpful.getCreatedAt()).isNull();

        WorkflowReviewReport reviewReport = new WorkflowReviewReport();
        assertThat(reviewReport.getReviewId()).isNull();
        assertThat(reviewReport.getReporterId()).isNull();
        assertThat(reviewReport.getReason()).isNull();
        assertThat(reviewReport.getDetails()).isNull();
        assertThat(reviewReport.getCreatedAt()).isNull();
    }

    @Test
    void compositeKeysImplementEqualsAndHashCode() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();

        WorkflowBookmarkId bm1 = new WorkflowBookmarkId(a, b);
        WorkflowBookmarkId bm2 = new WorkflowBookmarkId(a, b);
        assertThat(new WorkflowBookmarkId()).isNotEqualTo(bm1);
        assertThat(bm1).isEqualTo(bm2).hasSameHashCodeAs(bm2);
        assertThat(bm1).isNotEqualTo(new WorkflowBookmarkId(c, b));
        assertThat(bm1).isNotEqualTo(new WorkflowBookmarkId(a, c));
        assertThat(bm1).isNotEqualTo("other");

        WorkflowReviewHelpful.Key h1 = new WorkflowReviewHelpful.Key(a, b);
        WorkflowReviewHelpful.Key h2 = new WorkflowReviewHelpful.Key(a, b);
        assertThat(new WorkflowReviewHelpful.Key()).isNotEqualTo(h1);
        assertThat(h1).isEqualTo(h2).hasSameHashCodeAs(h2);
        assertThat(h1).isNotEqualTo(new WorkflowReviewHelpful.Key(c, b));
        assertThat(h1).isNotEqualTo(new WorkflowReviewHelpful.Key(a, c));
        assertThat(h1).isNotEqualTo("other");

        WorkflowLinkGrant.Key g1 = new WorkflowLinkGrant.Key(a, b);
        WorkflowLinkGrant.Key g2 = new WorkflowLinkGrant.Key(a, b);
        assertThat(new WorkflowLinkGrant.Key()).isNotEqualTo(g1);
        assertThat(g1).isEqualTo(g2).hasSameHashCodeAs(g2);
        assertThat(g1).isNotEqualTo(new WorkflowLinkGrant.Key(c, b));
        assertThat(g1).isNotEqualTo(new WorkflowLinkGrant.Key(a, c));
        assertThat(g1).isNotEqualTo("other");

        WorkflowReviewReport.Key rr1 = new WorkflowReviewReport.Key(a, b);
        WorkflowReviewReport.Key rr2 = new WorkflowReviewReport.Key(a, b);
        assertThat(new WorkflowReviewReport.Key()).isNotEqualTo(rr1);
        assertThat(rr1).isEqualTo(rr2).hasSameHashCodeAs(rr2);
        assertThat(rr1).isNotEqualTo(new WorkflowReviewReport.Key(c, b));
        assertThat(rr1).isNotEqualTo(new WorkflowReviewReport.Key(a, c));
        assertThat(rr1).isNotEqualTo("other");

        RunStepAudioPeaks.Key p1 = new RunStepAudioPeaks.Key(a, (short) 1, "a.wav");
        RunStepAudioPeaks.Key p2 = new RunStepAudioPeaks.Key(a, (short) 1, "a.wav");
        assertThat(new RunStepAudioPeaks.Key()).isNotEqualTo(p1);
        assertThat(p1).isEqualTo(p2).hasSameHashCodeAs(p2);
        assertThat(p1).isNotEqualTo(new RunStepAudioPeaks.Key(a, (short) 2, "a.wav"));
        assertThat(p1).isNotEqualTo(new RunStepAudioPeaks.Key(c, (short) 1, "a.wav"));
        assertThat(p1).isNotEqualTo(new RunStepAudioPeaks.Key(a, (short) 1, "b.wav"));
        assertThat(p1).isNotEqualTo("other");
    }
}
