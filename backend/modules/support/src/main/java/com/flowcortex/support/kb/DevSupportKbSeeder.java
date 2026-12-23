package com.flowcortex.support.kb;

import com.flowcortex.support.kb.KnowledgeBaseService.AdminArticle;
import com.flowcortex.support.kb.KnowledgeBaseService.ArticleDraft;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Seeds starter published Help Center articles under the {@code dev} profile so the Knowledge Base
 * and the Help Center Assistant work out of the box on a fresh local stack. Idempotent: existing
 * groups, slugs, and featured slots are left untouched.
 */
@Component
@Profile("dev")
class DevSupportKbSeeder implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(DevSupportKbSeeder.class);

    private static final String GROUP_GETTING_STARTED = "Bắt đầu & Credit";
    private static final String GROUP_TROUBLESHOOTING = "Xử lý sự cố & Tính năng";

    private record SeedArticle(String groupName, String slug, String title, String body, Integer featuredPosition) {
    }

    private static final List<SeedArticle> SEEDS = List.of(
            new SeedArticle(
                    GROUP_GETTING_STARTED,
                    "thieu-credit-va-kiem-tra-so-du",
                    "Vì sao tôi bị báo thiếu credit? (Not enough credit)",
                    """
                    Mỗi lượt chạy workflow trên Nodi / FlowCortex cần một lượng credit ước tính trước khi bắt đầu.
                    Hệ thống báo không đủ credit (not enough credit) khi số dư hiện tại thấp hơn chi phí ước tính
                    của workflow hoặc bước bạn sắp chạy.

                    Cách kiểm tra và xử lý:
                    1. Xem số dư credit còn lại ở góc trên bên phải thanh điều hướng (credits) hoặc trong Hồ sơ.
                    2. Kiểm tra dòng **Estimated cost** trước khi nhấn **Start run** để biết số credit cần dùng.
                    3. Nếu cần thêm credit, hãy nạp thêm (top up) hoặc nâng cấp gói. Với các lượt chạy bị lỗi
                       trước khi hoàn tất, phần credit chưa dùng sẽ được hoàn lại tự động.
                    """,
                    1),
            new SeedArticle(
                    GROUP_GETTING_STARTED,
                    "chay-workflow-dau-tien",
                    "Làm sao chạy workflow đầu tiên? (Run your first workflow)",
                    """
                    Để chạy workflow đầu tiên (run your first workflow) trên Nodi / FlowCortex:
                    1. Mở trang **Home**, **Explore** hoặc **Workflows** (`/workflows`) từ thanh menu bên trái.
                    2. Chọn một workflow có sẵn (ví dụ **Echo Demo**, **CV Checker** hoặc **Check a video file**).
                    3. Nhập dữ liệu đầu vào hoặc tải tệp lên theo hướng dẫn, xem chi phí credit ước tính
                       rồi nhấn **Start** / **Start run**.
                    4. Theo dõi tiến độ và kết quả của tất cả lượt chạy trong mục **Runs** (`/runs`).
                    """,
                    2),
            new SeedArticle(
                    GROUP_TROUBLESHOOTING,
                    "vi-sao-luot-chay-bi-loi",
                    "Vì sao lượt chạy bị lỗi? (Why did my run fail?)",
                    """
                    Một lượt chạy workflow có thể bị lỗi (run failed) vì một trong các lý do sau:
                    - Tệp tải lên sai định dạng, vượt dung lượng cho phép hoặc bị hỏng.
                    - Dịch vụ AI bên ngoài tạm thời quá tải hoặc quá thời gian chờ (timeout).
                    - Tài khoản không đủ credit khi bước tiếp theo bắt đầu xử lý.

                    Cách khắc phục:
                    1. Mở mục **Runs** (`/runs`) và chọn lượt chạy bị lỗi để xem bước nào gặp sự cố.
                    2. Nếu là lỗi tạm thời từ AI, nhấn **Retry run** để chạy lại từ bước chưa hoàn thành
                       mà không cần chạy lại từ đầu.
                    3. Nếu lỗi vẫn lặp lại, hãy gửi yêu cầu hỗ trợ (**Send a support request**)
                       kèm mã lượt chạy để đội ngũ kiểm tra.
                    """,
                    3),
            new SeedArticle(
                    GROUP_TROUBLESHOOTING,
                    "huong-dan-cv-checker",
                    "Hướng dẫn dùng CV Checker (Evaluate CV & Recommend Jobs)",
                    """
                    **CV Checker** (`/check-cv`) giúp đánh giá CV định dạng PDF theo chuẩn ATS, đề xuất chỉnh sửa
                    theo cấu trúc STAR kèm xem trước PDF đối chiếu, gợi ý câu hỏi phỏng vấn kèm câu trả lời mẫu,
                    và tìm việc làm phù hợp.

                    Bạn có thể chuyển ngôn ngữ báo cáo giữa tiếng Việt và tiếng Anh ngay trên màn hình kết quả,
                    và xem lại lịch sử các lần kiểm tra CV trong trang **Runs** (`/runs`).
                    """,
                    null));

    private final KnowledgeBaseService knowledgeBase;
    private final TopicGroupRepository groups;
    private final ArticleRepository articles;

    DevSupportKbSeeder(KnowledgeBaseService knowledgeBase, TopicGroupRepository groups, ArticleRepository articles) {
        this.knowledgeBase = knowledgeBase;
        this.groups = groups;
        this.articles = articles;
    }

    @Override
    public void run(ApplicationArguments args) {
        seed();
    }

    int seed() {
        Map<String, UUID> groupIds = new HashMap<>();
        for (TopicGroup group : groups.findAllByOrderByPositionAscNameAsc()) {
            groupIds.put(group.getName(), group.getId());
        }
        Set<Integer> usedFeatured = articles.findByFeaturedPositionNotNull().stream()
                .map(article -> Integer.valueOf(article.getFeaturedPosition()))
                .collect(Collectors.toSet());

        int created = 0;
        for (SeedArticle seed : SEEDS) {
            if (articles.existsBySlug(seed.slug())) {
                continue;
            }
            UUID groupId = groupIds.computeIfAbsent(seed.groupName(), name -> knowledgeBase.createGroup(name).id());
            Integer featured = seed.featuredPosition();
            if (featured != null && (usedFeatured.contains(featured) || usedFeatured.size() >= 3)) {
                featured = null;
            }
            AdminArticle article = knowledgeBase.createArticle(
                    new ArticleDraft(groupId, seed.slug(), seed.title(), seed.body().strip(), featured));
            knowledgeBase.publish(article.id());
            if (featured != null) {
                usedFeatured.add(featured);
            }
            created++;
        }
        if (created > 0) {
            LOG.info("[dev-seed] published {} starter Help Center articles", created);
        }
        return created;
    }
}
