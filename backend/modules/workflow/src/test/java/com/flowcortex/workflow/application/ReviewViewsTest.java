package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaDownload;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.application.ReviewViews.HelpfulResult;
import com.flowcortex.workflow.application.ReviewViews.ReviewImageView;
import com.flowcortex.workflow.application.ReviewViews.ReviewListItemView;
import com.flowcortex.workflow.application.ReviewViews.ReviewPage;
import com.flowcortex.workflow.application.ReviewViews.ReviewView;
import com.flowcortex.workflow.domain.WorkflowReview;
import com.flowcortex.workflow.domain.WorkflowReviewImage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReviewViewsTest {

    @Test
    void buildsReviewViewWithSignedUrlsAndRedactedToString() {
        MediaJobs mediaJobs = mock(MediaJobs.class);
        Instant now = Instant.parse("2026-08-10T10:00:00Z");
        Instant exp = now.plusSeconds(300);
        UUID reviewId = UUID.randomUUID();
        WorkflowReview review = WorkflowReview.create(reviewId, UUID.randomUUID(), UUID.randomUUID(), 5, "Great", now);

        WorkflowReviewImage png = new WorkflowReviewImage(UUID.randomUUID(), reviewId, 0, "b", "k0", "image/png",
                100L, now);
        WorkflowReviewImage jpg = new WorkflowReviewImage(UUID.randomUUID(), reviewId, 1, "b", "k1", "image/jpeg",
                100L, now);
        WorkflowReviewImage webp = new WorkflowReviewImage(UUID.randomUUID(), reviewId, 2, "b", "k2", "image/webp",
                100L, now);
        WorkflowReviewImage unknown = new WorkflowReviewImage(UUID.randomUUID(), reviewId, 3, "b", "k3", "image/avif",
                100L, now);

        when(mediaJobs.presignedGet("b", "k0", "review-0.png")).thenReturn(new MediaDownload("https://secret/0", exp));
        when(mediaJobs.presignedGet("b", "k1", "review-1.jpg")).thenReturn(new MediaDownload("https://secret/1", exp));
        when(mediaJobs.presignedGet("b", "k2", "review-2.webp")).thenReturn(new MediaDownload("https://secret/2", exp));
        when(mediaJobs.presignedGet("b", "k3", "review-3.img")).thenReturn(new MediaDownload("https://secret/3", exp));

        ReviewView view = ReviewViews.view(mediaJobs, review, List.of(png, jpg, webp, unknown));

        assertThat(view.id()).isEqualTo(reviewId);
        assertThat(view.rating()).isEqualTo(5);
        assertThat(view.body()).isEqualTo("Great");
        assertThat(view.helpfulCount()).isZero();
        assertThat(view.createdAt()).isEqualTo(now);
        assertThat(view.updatedAt()).isEqualTo(now);
        assertThat(view.images()).hasSize(4);
        assertThat(view.images().getFirst().url()).isEqualTo("https://secret/0");
        assertThat(view.images().getFirst().toString())
                .doesNotContain("https://secret/0")
                .contains("<redacted>");

        ReviewListItemView item = new ReviewListItemView(reviewId, 5, "Great", view.images(), 1, now, now,
                true, true, "Alice");
        ReviewPage page = new ReviewPage(List.of(item), 1L, 0, 20);
        HelpfulResult helpful = new HelpfulResult(true, 1);
        assertThat(page.total()).isEqualTo(1L);
        assertThat(page.data()).containsExactly(item);
        assertThat(helpful.helpful()).isTrue();
        assertThat(helpful.helpfulCount()).isEqualTo(1);
    }

    @Test
    void signedHandlesEmptyImageList() {
        MediaJobs mediaJobs = mock(MediaJobs.class);
        List<ReviewImageView> images = ReviewViews.signed(mediaJobs, List.of());
        assertThat(images).isEmpty();
    }
}
