package com.flowcortex.workflow.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.media.api.UploadGrant;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.workflow.api.MarketplaceItemView;
import com.flowcortex.workflow.api.RunStepCredits;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowCostEstimator;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.api.WorkflowVisibility;
import com.flowcortex.workflow.api.batch.BatchFormat;
import com.flowcortex.workflow.api.batch.BatchRowView;
import com.flowcortex.workflow.api.batch.BatchRunService;
import com.flowcortex.workflow.api.batch.BatchView;
import com.flowcortex.workflow.api.schedule.ScheduleFireView;
import com.flowcortex.workflow.api.schedule.ScheduleFrequency;
import com.flowcortex.workflow.api.schedule.ScheduleListItemView;
import com.flowcortex.workflow.api.schedule.ScheduleService;
import com.flowcortex.workflow.api.schedule.ScheduleView;
import com.flowcortex.workflow.api.schedule.SetSchedule;
import com.flowcortex.workflow.application.MarketplaceService;
import com.flowcortex.workflow.application.RatingSummary;
import com.flowcortex.workflow.application.ReviewViews;
import com.flowcortex.workflow.application.WorkflowBookmarkService;
import com.flowcortex.workflow.application.WorkflowReportService;
import com.flowcortex.workflow.application.WorkflowReviewService;
import com.flowcortex.workflow.domain.ReviewSort;
import com.flowcortex.workflow.web.BatchRunRequests.CreateBatchRequest;
import com.flowcortex.workflow.web.ScheduleRequests.SetScheduleRequest;
import jakarta.validation.ConstraintValidatorContext;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;

class SchedulesBatchMarketplaceReviewsTest {

    private final UUID userId = UUID.randomUUID();
    private final UUID wfId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-12-01T10:00:00Z");
    private final Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final WorkflowCostEstimator costs = mock(WorkflowCostEstimator.class);
    private final RunStepCredits stepCredits = mock(RunStepCredits.class);

    @BeforeEach
    void setUp() {
        when(users.require(jwt)).thenReturn(userId);
    }

    private WorkflowView sampleWorkflow() {
        return new WorkflowView(wfId, userId, "Demo", WorkflowVisibility.PUBLIC, now, now, List.of(),
                true, "published", null, null);
    }

    @Test
    void schedulesControllersRequestsAndResponsesCoverAllBranches() {
        ScheduleService service = mock(ScheduleService.class);
        SchedulesController controller = new SchedulesController(service, users, credits, stepCredits);
        MySchedulesController myController = new MySchedulesController(service, users);

        UUID schedId = UUID.randomUUID();
        OffsetDateTime nextLocal = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        ScheduleView activeView = new ScheduleView(schedId, wfId, ScheduleFrequency.WEEKLY, DayOfWeek.MONDAY, null,
                LocalTime.of(8, 30), "UTC", "active", null, null, now, nextLocal, "in", true, now, now);
        ScheduleView pausedView = new ScheduleView(schedId, wfId, ScheduleFrequency.DAILY, null, null,
                LocalTime.of(9, 0), "UTC", "paused", now, "member", null, null, null, false, now, now);

        SetScheduleRequest reqFull = new SetScheduleRequest("weekly", "monday", null, "08:30", "UTC", true, "in", true);
        SetSchedule cmd = reqFull.toSetSchedule();
        assertThat(cmd.frequency()).isEqualTo(ScheduleFrequency.WEEKLY);
        assertThat(cmd.dayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(cmd.active()).isTrue();
        assertThat(cmd.acknowledgeCost()).isTrue();

        SetScheduleRequest reqDefaults = new SetScheduleRequest("daily", null, null, "09:00", null, null, null, null);
        SetSchedule cmdDef = reqDefaults.toSetSchedule();
        assertThat(cmdDef.timezone()).isEqualTo(ScheduleRequests.DEFAULT_TIME_ZONE);
        assertThat(cmdDef.active()).isTrue();
        assertThat(cmdDef.acknowledgeCost()).isFalse();

        SetScheduleRequest reqInactive = new SetScheduleRequest("monthly", null, 15, "09:00", "UTC", false, null, false);
        assertThat(reqInactive.toSetSchedule().active()).isFalse();

        when(service.set(userId, wfId, cmd)).thenReturn(activeView);
        assertThat(controller.set(jwt, wfId, reqFull).getBody().dayOfWeek()).isEqualTo("monday");
        when(service.get(userId, wfId)).thenReturn(pausedView);
        assertThat(controller.get(jwt, wfId).getBody().nextRunLocal()).isNull();
        assertThat(controller.delete(jwt, wfId).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(service).delete(userId, wfId);
        when(service.pause(userId, wfId)).thenReturn(pausedView);
        assertThat(controller.pause(jwt, wfId).getBody().status()).isEqualTo("paused");
        when(service.resume(userId, wfId)).thenReturn(activeView);
        assertThat(controller.resume(jwt, wfId).getBody().status()).isEqualTo("active");

        RunView run = new RunView(UUID.randomUUID(), wfId, userId, "running", "in", null, now, null, List.of());
        when(service.runNow(userId, wfId)).thenReturn(run);
        assertThat(controller.runNow(jwt, wfId).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ScheduleFireView fire = new ScheduleFireView(UUID.randomUUID(), "scheduled", now, "started",
                run.id(), "running", null, null, now);
        when(service.history(userId, wfId, 0, 20)).thenReturn(new PageView<>(List.of(fire), 0, 20, 1));
        assertThat(controller.history(jwt, wfId, 0, 20).getBody().items()).hasSize(1);

        when(service.list(userId, "active", 0, 20))
                .thenReturn(new PageView<>(List.of(new ScheduleListItemView(activeView, "Demo")), 0, 20, 1));
        assertThat(myController.list(jwt, "active", 0, 20).getBody().items()).hasSize(1);

        ScheduleRequests.ValidSchedule.Validator validator = new ScheduleRequests.ValidSchedule.Validator();
        ConstraintValidatorContext ctx = mock(ConstraintValidatorContext.class);
        ConstraintValidatorContext.ConstraintViolationBuilder builder =
                mock(ConstraintValidatorContext.ConstraintViolationBuilder.class);
        ConstraintValidatorContext.ConstraintViolationBuilder.NodeBuilderCustomizableContext node =
                mock(ConstraintValidatorContext.ConstraintViolationBuilder.NodeBuilderCustomizableContext.class);
        when(ctx.getDefaultConstraintMessageTemplate()).thenReturn("invalid");
        when(ctx.buildConstraintViolationWithTemplate("invalid")).thenReturn(builder);
        when(builder.addPropertyNode(any())).thenReturn(node);

        assertThat(validator.isValid(null, ctx)).isTrue();
        assertThat(validator.isValid(reqFull, ctx)).isTrue();
        assertThat(validator.isValid(reqDefaults, ctx)).isTrue();
        assertThat(validator.isValid(reqInactive, ctx)).isTrue();
        assertThat(validator.isValid(new SetScheduleRequest("weekly", null, null, "08:00", "UTC", true, null, null), ctx))
                .isFalse();
        assertThat(validator.isValid(new SetScheduleRequest("monthly", null, null, "08:00", "Bad/Zone", true, null, null), ctx))
                .isFalse();
    }

    @Test
    void batchRunsControllerRequestsAndResponsesCoverAllBranches() {
        BatchRunService service = mock(BatchRunService.class);
        BatchRunsController controller = new BatchRunsController(service, users);
        UUID batchId = UUID.randomUUID();
        BatchView view = new BatchView(batchId, wfId, "Demo", "Batch 1", "running", 2, 3, 1, 1, 1, 0, 0,
                null, null, null, now, null);
        BatchRowView row = new BatchRowView(0, null, "hello", "completed", UUID.randomUUID(), null, null, now, now);

        CreateBatchRequest byRows = new CreateBatchRequest("B1", null, List.of("a"), null, true, 2, true);
        CreateBatchRequest byContent = new CreateBatchRequest("B2", "a\nb", null, BatchFormat.CSV, false, 1, false);
        CreateBatchRequest both = new CreateBatchRequest("B3", "a", List.of("a"), null, null, null, null);
        CreateBatchRequest neither = new CreateBatchRequest("B4", null, null, null, null, null, null);
        assertThat(byRows.isExactlyOneInput()).isTrue();
        assertThat(byContent.isExactlyOneInput()).isTrue();
        assertThat(both.isExactlyOneInput()).isFalse();
        assertThat(neither.isExactlyOneInput()).isFalse();

        when(service.create(eq(userId), eq(wfId), any())).thenReturn(view);
        assertThat(controller.create(jwt, wfId, byRows).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        when(service.list(userId, wfId, "running", 0, 20)).thenReturn(new PageView<>(List.of(view), 0, 20, 1));
        assertThat(controller.list(jwt, wfId, "running", 0, 20).getBody().items()).hasSize(1);
        when(service.get(userId, batchId)).thenReturn(view);
        assertThat(controller.get(jwt, batchId).getBody().id()).isEqualTo(batchId);
        when(service.rows(userId, batchId, "completed", 0, 50)).thenReturn(new PageView<>(List.of(row), 0, 50, 1));
        assertThat(controller.rows(jwt, batchId, "completed", 0, 50).getBody().items()).hasSize(1);
        when(service.pause(userId, batchId)).thenReturn(view);
        assertThat(controller.pause(jwt, batchId).getStatusCode()).isEqualTo(HttpStatus.OK);
        when(service.resume(userId, batchId)).thenReturn(view);
        assertThat(controller.resume(jwt, batchId).getStatusCode()).isEqualTo(HttpStatus.OK);
        when(service.cancel(userId, batchId)).thenReturn(view);
        assertThat(controller.cancel(jwt, batchId).getStatusCode()).isEqualTo(HttpStatus.OK);
        when(service.retry(userId, batchId, false)).thenReturn(view);
        assertThat(controller.retry(jwt, batchId, null).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        when(service.retry(userId, batchId, true)).thenReturn(view);
        assertThat(controller.retry(jwt, batchId, new BatchRunRequests.RetryBatchRequest(true)).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
    }

    @Test
    void marketplaceBookmarksReviewsAndReportsControllersCoverAllRoutes() {
        MarketplaceService marketplace = mock(MarketplaceService.class);
        MarketplaceController mpController = new MarketplaceController(marketplace, users, costs);
        WorkflowView wf = sampleWorkflow();
        MarketplaceItemView item = new MarketplaceItemView(wf, "Alice", new BigDecimal("4.50"), 2, 10, true);

        when(marketplace.browse(eq(userId), any())).thenReturn(new MarketplaceService.MarketplacePage(List.of(item), 1));
        assertThat(mpController.list(jwt, "demo", List.of("llm"), "trending", 0, 20).getBody().data()).hasSize(1);
        when(marketplace.recommended(userId, 10)).thenReturn(List.of(item));
        assertThat(mpController.recommended(jwt, 10).getBody().data()).hasSize(1);
        when(marketplace.similar(userId, wfId, 8)).thenReturn(List.of(item));
        assertThat(mpController.similar(jwt, wfId, 8).getBody().data()).hasSize(1);
        when(marketplace.facets()).thenReturn(List.of(new MarketplaceService.StepTypeFacet("llm", 5)));
        assertThat(mpController.facets(jwt).getBody().stepTypes()).hasSize(1);
        when(marketplace.stats()).thenReturn(new MarketplaceService.CatalogueStats(10, 4));
        assertThat(mpController.stats(jwt).getBody().totalWorkflows()).isEqualTo(10);
        when(marketplace.counts(userId)).thenReturn(new MarketplaceService.WorkflowCounts(3, 2));
        assertThat(mpController.counts(jwt).getBody().saved()).isEqualTo(2);

        WorkflowBookmarkService bookmarkService = mock(WorkflowBookmarkService.class);
        WorkflowBookmarksController bmController = new WorkflowBookmarksController(bookmarkService, users, costs);
        when(bookmarkService.set(userId, wfId, true)).thenReturn(true);
        assertThat(bmController.setBookmark(jwt, wfId, new WorkflowBookmarksController.BookmarkRequest(true))
                .getBody().bookmarked()).isTrue();
        when(bookmarkService.get(userId, wfId)).thenReturn(true);
        assertThat(bmController.getBookmark(jwt, wfId).getBody().bookmarked()).isTrue();
        when(bookmarkService.page(userId, 0, 20)).thenReturn(new WorkflowBookmarkService.BookmarkPage(
                List.of(new WorkflowBookmarkService.BookmarkedWorkflow(wf, now)), 1));
        assertThat(bmController.listBookmarked(jwt, 0, 20).getBody().data()).hasSize(1);

        WorkflowReviewService reviewService = mock(WorkflowReviewService.class);
        WorkflowReviewsController revController = new WorkflowReviewsController(reviewService, users);
        UUID reviewId = UUID.randomUUID();
        ReviewViews.ReviewImageView img = new ReviewViews.ReviewImageView(UUID.randomUUID(), "https://img", now);
        ReviewViews.ReviewView rv = new ReviewViews.ReviewView(reviewId, 5, "Great", List.of(img), 2, now, now);
        ReviewViews.ReviewListItemView listItem = new ReviewViews.ReviewListItemView(reviewId, 5, "Great",
                List.of(img), 2, now, now, true, true, "Alice");

        when(reviewService.write(userId, wfId, BigDecimal.valueOf(5), "Great", List.of())).thenReturn(rv);
        assertThat(revController.putMyReview(jwt, wfId,
                new WorkflowReviewsController.ReviewRequest(BigDecimal.valueOf(5), "Great", List.of()))
                .getBody().rating()).isEqualTo(5);
        when(reviewService.mine(userId, wfId)).thenReturn(rv);
        assertThat(revController.getMyReview(jwt, wfId).getBody().images()).hasSize(1);
        assertThat(revController.deleteMyReview(jwt, wfId).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(reviewService).deleteMine(userId, wfId);

        when(reviewService.page(userId, wfId, ReviewSort.NEWEST, 5, true, false, 0, 20))
                .thenReturn(new ReviewViews.ReviewPage(List.of(listItem), 1, 0, 20));
        assertThat(revController.listReviews(jwt, wfId, "newest", 5, true, false, 0, 20).getBody().data()).hasSize(1);

        when(reviewService.page(userId, wfId, ReviewSort.HELPFUL, null, false, false, 0, 20))
                .thenReturn(new ReviewViews.ReviewPage(List.of(listItem), 1, 0, 20));
        assertThat(revController.listReviews(jwt, wfId, "helpful", null, false, false, 0, 20).getBody().data())
                .hasSize(1);

        when(reviewService.summary(userId, wfId))
                .thenReturn(new ReviewViews.ReviewSummaryView(
                        new RatingSummary(new BigDecimal("4.50"), 2, Map.of("5", 1L, "4", 1L)), true));
        WorkflowReviewsController.ReviewSummaryResponse summaryBody = revController.getReviewSummary(jwt, wfId)
                .getBody();
        assertThat(summaryBody.total()).isEqualTo(2);
        assertThat(summaryBody.canReview()).isTrue();

        when(reviewService.setHelpful(userId, wfId, reviewId, true)).thenReturn(new ReviewViews.HelpfulResult(true, 3));
        assertThat(revController.setReviewHelpful(jwt, wfId, reviewId,
                new WorkflowReviewsController.HelpfulRequest(true)).getBody().helpfulCount()).isEqualTo(3);

        assertThat(revController.reportReview(jwt, wfId, reviewId,
                new WorkflowReviewsController.ReportRequest("spam", "details")).getBody().reported()).isTrue();
        verify(reviewService).report(userId, wfId, reviewId, "spam", "details");

        WorkflowReviewImageUploadsController imgController =
                new WorkflowReviewImageUploadsController(reviewService, users);
        UploadGrant grant = new UploadGrant(UUID.randomUUID(), "https://put", "PUT", Map.of(), now, 1024);
        when(reviewService.imageGrant(userId, wfId, "pic.png", 500L)).thenReturn(grant);
        assertThat(imgController.createReviewImageUpload(jwt, wfId, new UploadsController.UploadRequest("pic.png", 500L))
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);

        WorkflowReportService reportService = mock(WorkflowReportService.class);
        WorkflowReportsController reportController = new WorkflowReportsController(reportService, users);
        assertThat(reportController.report(jwt, wfId, new ReportWorkflowRequest("spam", "bad")).getBody().reported())
                .isTrue();
        verify(reportService).report(userId, wfId, "spam", "bad");
    }
}
