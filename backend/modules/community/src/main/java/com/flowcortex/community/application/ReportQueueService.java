package com.flowcortex.community.application;

import com.flowcortex.community.application.PostService.Image;
import com.flowcortex.community.infrastructure.PostRepository;
import com.flowcortex.community.infrastructure.PostRepository.PostImage;
import com.flowcortex.community.infrastructure.ReportRepository;
import com.flowcortex.community.infrastructure.ReportRepository.Kind;
import com.flowcortex.community.infrastructure.ReportRepository.ReportLine;
import com.flowcortex.community.infrastructure.ReportRepository.ReportedContent;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What staff see and do about reported posts and replies. No view names a reporter. Every action works only on reported
 * content, else 404, and repeating one changes nothing.
 */
@Service
public class ReportQueueService {

    public record ReasonCount(String reason, long count) {
    }

    /**
     * One reported post or reply with its images.
     *
     * @param reasons most given first; like {@code notes}, from the open reports while there are any, else from all
     */
    public record ReportedView(ReportedContent content, List<Image> images, List<ReasonCount> reasons,
            List<String> notes) {
    }

    private final ReportRepository reports;
    private final PostRepository posts;
    private final PostImages images;
    private final PostNotices notices;
    private final Clock clock;

    ReportQueueService(ReportRepository reports, PostRepository posts, PostImages images, PostNotices notices,
            Clock clock) {
        this.reports = reports;
        this.posts = posts;
        this.images = images;
        this.notices = notices;
        this.clock = clock;
    }

    /** @param open content with an open report, or content whose reports are all closed */
    @Transactional(readOnly = true)
    public PageView<ReportedView> list(boolean open, int page, int size) {
        List<ReportedContent> rows = reports.page(open, size, (long) page * size);
        List<UUID> ids = rows.stream().map(ReportedContent::id).toList();
        Map<UUID, List<ReportLine>> lines = reports.lines(ids, open).stream()
                .collect(Collectors.groupingBy(ReportLine::contentId));
        Map<UUID, List<PostImage>> stored = posts.images(ids);
        return new PageView<>(rows.stream().map(row -> view(row, stored.getOrDefault(row.id(), List.of()),
                lines.getOrDefault(row.id(), List.of()))).toList(), page, size, reports.count(open));
    }

    /** Takes the content away from every reader, closes its open reports and tells the author once. */
    @Transactional
    public void hide(UUID staffId, Kind kind, UUID contentId) {
        requireReported(kind, contentId);
        reports.setHidden(kind, contentId, true)
                .ifPresent(changed -> notices.hidden(changed.authorId(), kind, changed.postId()));
        reports.close(kind, contentId, "hidden", staffId, clock.instant());
    }

    /** Shows hidden content again. */
    @Transactional
    public void restore(Kind kind, UUID contentId) {
        requireReported(kind, contentId);
        reports.setHidden(kind, contentId, false);
    }

    /** Closes the open reports and leaves the content as it is. */
    @Transactional
    public void dismiss(UUID staffId, Kind kind, UUID contentId) {
        requireReported(kind, contentId);
        reports.close(kind, contentId, "dismissed", staffId, clock.instant());
    }

    private void requireReported(Kind kind, UUID contentId) {
        if (!reports.isReported(kind, contentId)) {
            throw new NotFoundException(new LocalizedMessage("community.report.notFound"));
        }
    }

    private ReportedView view(ReportedContent row, List<PostImage> stored, List<ReportLine> lines) {
        List<ReasonCount> reasons = lines.stream()
                .collect(Collectors.groupingBy(ReportLine::reason, Collectors.counting())).entrySet().stream()
                .map(entry -> new ReasonCount(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparingLong(ReasonCount::count).reversed().thenComparing(ReasonCount::reason))
                .toList();
        return new ReportedView(row, stored.stream()
                .map(image -> new Image(image.id(), images.url(image), image.width(), image.height())).toList(),
                reasons, lines.stream().map(ReportLine::details).filter(Objects::nonNull).toList());
    }
}
