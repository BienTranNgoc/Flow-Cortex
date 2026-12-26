# Ma trận yêu cầu và ca kiểm thử

Mỗi dòng dưới đây là một đường kiểm chứng từ hành vi đến điểm vào và assertion. Liên kết đến mã tự động không thay thế log chạy. Khi ghi kết quả, dùng [quy ước trạng thái](strategy.md).

| Yêu cầu và use case | Điểm vào | Kết quả cần kiểm tra | Mã tự động |
|---|---|---|---|
| [UC-AUTH-01](../features/accounts/README.md) | [Đăng ký](../openapi.yaml#L8126) | Tạo tài khoản, nhận token và đăng nhập được | [AUTH-IT-01](../../backend/boot/app/src/test/java/com/flowcortex/app/user/UserAuthEndpointsIT.java#L236) |
| [UC-AUTH-02](../features/accounts/README.md) | [Đăng nhập](../openapi.yaml#L8210) | Mật khẩu sai trả 401 Problem Detail | [AUTH-IT-02](../../backend/boot/app/src/test/java/com/flowcortex/app/user/UserAuthEndpointsIT.java#L127) |
| [UC-CV-01](../features/check-cv/README.md) | [Đánh giá CV](../openapi.yaml#L6350) | Tắt dịch vụ thì dừng trước khi tính phí, lỗi nhà cung cấp hoàn credit và quota | [Cờ tắt](../../backend/modules/cvcheck/src/test/java/com/flowcortex/cvcheck/web/CvCheckControllerTest.java#L74), [hoàn phí](../../backend/modules/cvcheck/src/test/java/com/flowcortex/cvcheck/web/CvCheckControllerTest.java#L133) |
| [Xuất bản](../features/workflow-builder/README.md) | [Cập nhật workflow](../openapi.yaml#L10300) | Bản sẵn sàng chỉ gửi trạng thái published, bản lỗi không mở hộp thoại | [Cho phép](../../frontend/src/features/workflowBuilder/PublishDialog.test.tsx#L26), [chặn](../../frontend/src/features/workflowBuilder/PublishDialog.test.tsx#L44) |
| [Sửa lượt chạy](../features/run-history/README.md) | [Run theo ID](../openapi.yaml#L10846) | Đổi tên và gắn sao của mình, từ chối lượt người khác | [Kiểm tra quyền](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunHistoryEndpointsIT.java#L163) |
| [Tỉ lệ thành công](../features/run-history/README.md) | [Usage summary](../openapi.yaml#L13218) | Tử và mẫu cùng phản hồi | [Hiển thị tỉ lệ](../../frontend/src/features/runHistory/RunHistoryPage.test.tsx#L178) |
| [Job nhà cung cấp](../../worker/README.md) | [Schema job](../../contracts/provider-job.schema.json) | Chấp nhận mẫu đúng và từ chối trường sai | [Hợp lệ](../../worker/tests/test_contracts.py#L135), [ngoài schema](../../worker/tests/test_contracts.py#L185) |

## Từ giao diện đến dữ liệu

Các đường tra cứu dưới đây nối ca kiểm thử ở bảng trên với controller và migration ban đầu. Khi kiểm tra cột hiện hành, dùng [các migration](../../backend/boot/app/src/main/resources/db/migration).

| Màn hình | Module và controller | Hợp đồng HTTP | Nguồn dữ liệu ban đầu |
|---|---|---|---|
| /login | [user · AuthController](../../backend/modules/user/src/main/java/com/flowcortex/user/web/AuthController.java) | [Đăng nhập](../openapi.yaml#L8210) | [app_user](../../backend/boot/app/src/main/resources/db/migration/V2026.09.22.001__user.sql#L8) |
| /runs | [workflow · RunHistoryController](../../backend/modules/workflow/src/main/java/com/flowcortex/workflow/web/RunHistoryController.java) | [Tổng hợp](../openapi.yaml#L13218) | [workflow_run](../../backend/boot/app/src/main/resources/db/migration/V2026.09.22.002__workflow.sql#L38) |
| /check-cv | [cvcheck · CvCheckController](../../backend/modules/cvcheck/src/main/java/com/flowcortex/cvcheck/web/CvCheckController.java) | [Đánh giá](../openapi.yaml#L6350) | [cv_check_quota_usage](../../backend/boot/app/src/main/resources/db/migration/V2026.12.03.472__cv_check_quota_usage.sql#L11) |

## Tra cứu theo nhóm

Chọn một ca đại diện mỗi nhóm. Xem đặc tả để đọc các nhánh còn lại, điều kiện chạy và ca thủ công.

| Đặc tả | Ca tự động đại diện |
|---|---|
| [Vai trò và nhật ký quản trị](../features/access-management/README.md) | [Môi trường chặn sửa vai trò](../../admin/src/features/roles/RbacRuntimeSwitch.test.tsx#L207) |
| [Thanh toán, thông báo, tích hợp và tài liệu](../features/account-system/README.md) | [Kiểm thử điều hướng và hồ sơ](../../frontend/src/features/billing/BillingProfilesPage.test.tsx#L32) |
| [Tài khoản và xác thực](../features/accounts/README.md) | [registerNewEmailReturns201WithTokenAndTheAccountCanLogIn](../../backend/boot/app/src/test/java/com/flowcortex/app/user/UserAuthEndpointsIT.java#L235) |
| [Giao diện đăng nhập theo mùa](../features/auth-seasonal-look/README.md) | [AuthLookServiceTest](../../backend/modules/settings/src/test/java/com/flowcortex/settings/application/AuthLookServiceTest.java#L59) |
| [Chạy hàng loạt (batch runs)](../features/batch-runs/README.md) | [aFilteredPageOfAFiveThousandBatchOwnerCostsTwoStatementsAndWalksTheOwnerIndexWithoutASort](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/BatchRunRepositoryIT.java#L554) |
| [Mô hình chat và sổ sử dụng](../features/chat-models/README.md) | [Thử lại sau gián đoạn rồi chuyển sang mô hình kế tiếp](../../backend/modules/llm/src/test/java/com/flowcortex/llm/gateway/ChatGatewayTest.java#L142) |
| [Check CV](../features/check-cv/README.md) | [Đánh giá có JD](../../frontend/src/features/cvCheck/CvCheckPage.test.tsx#L297) |
| [Thông báo và tùy chọn nhận tin](../features/communications/README.md) | [Đọc và mở đích](../../frontend/src/features/notifications/NotificationBell.test.tsx#L63) |
| [Cộng đồng: hồ sơ công khai, theo dõi, chặn và bảng tin](../features/community/README.md) | [Khách chỉ đọc được phần chủ hồ sơ đã mở](../../backend/boot/app/src/test/java/com/flowcortex/app/community/CommunityProfileIT.java#L85) |
| [Video theo kịch bản cảnh (composed video)](../features/composed-video/README.md) | [Từ chối kịch bản không có cảnh hoặc có bảy cảnh](../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/api/ComposedVideoPlanTest.java#L31) |
| [Bản nháp và xuất bản nội dung](../features/content-management/README.md) | [Không gửi lại bản không đổi](../../admin/src/features/content/DocumentEditor.test.tsx#L59) |
| [Nạp credit bằng VietQR mô phỏng](../features/credit-topup/README.md) | [anAnonymousCallerReadsTheThreeSeededPackagesInBothLanguages](../../backend/boot/app/src/test/java/com/flowcortex/app/billing/CatalogueEndpointIT.java#L64) |
| [Sổ credit và điều chỉnh credit](../features/credits/README.md) | [`PlanCreditsIT`](../../backend/boot/app/src/test/java/com/flowcortex/app/credit/PlanCreditsIT.java#L68) |
| [Dữ liệu, tài nguyên và trò chuyện AI](../features/data-assets-ai/README.md) | [Tải thêm](../../frontend/src/features/assets/AssetsPage.test.tsx#L181) |
| [Kết nối dịch vụ ngoài](../features/integrations/README.md) | [Dịch vụ chưa hỗ trợ](../../frontend/src/features/integrations/IntegrationsPage.test.tsx#L67) |
| [Bước sinh văn bản `llm.text` và định tuyến ghim](../features/llm-text/README.md) | [Bước không ghim dùng mô hình mặc định và trừ chi phí token thực](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/LlmTextPinRoutingIT.java#L135) |
| [Khám phá quy trình](../features/marketplace/README.md) | [Ẩn đồng nhất trên bốn danh sách](../../frontend/src/features/marketplace/useMarketplace.test.ts#L55) |
| [Theo dõi tác vụ media](../features/media-jobs/README.md) | [Thông báo engine](../../admin/src/features/mediaJobs/MediaJobsPage.test.tsx#L134) |
| [Trò chuyện: sửa tin, hàng đợi, nháp, đánh giá, chỉ dẫn, ghi nhớ, lượt chạy và kịch bản video](../features/member-chat/README.md) | [Lưu lý do đánh giá đã cắt khoảng trắng và xóa khi gỡ đánh giá](../../backend/modules/chat/src/test/java/com/flowcortex/chat/web/MessageControllerTest.java#L74) |
| [Thùng rác của thành viên](../features/member-trash/README.md) | [Xóa vĩnh viễn định nghĩa nhưng giữ lịch sử chạy](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowTrashIT.java#L94) |
| [Hướng dẫn người mới](../features/onboarding/README.md) | [Lưu tiến độ từng bước](../../frontend/src/features/onboarding/OnboardingFlow.test.tsx#L127) |
| [Rà soát thanh toán](../features/payment-management/README.md) | [quyền sửa](../../admin/src/features/paymentSettings/paymentSettingRow.test.ts#L39) |
| [Bảng giá gói tháng](../features/plan-catalogue/README.md) | [theSeededTiersCarryXoodPricesCreditsAndCopy](../../backend/boot/app/src/test/java/com/flowcortex/app/billing/PlanCatalogueIT.java#L120) |
| [Công tắc tính năng](../features/platform-settings/README.md) | [Phân biệt ba loại công tắc](../../admin/src/features/featureSwitches/FeatureSwitchesPage.test.tsx#L62) |
| [Tạo video quảng cáo](../features/ad-video/README.md) | [Trạng thái mặc định trong AI Catalog](../../backend/boot/app/src/test/java/com/flowcortex/app/llm/ModelCatalogCoverageIT.java#L73) |
| [Lịch sử chạy và mục chờ duyệt](../features/run-history/README.md) | [Không gửi bản sửa chỉ có khoảng trắng](../../frontend/src/features/workflow/ApprovalPanel.test.tsx#L122) |
| [Thử lại và chạy tiếp lượt chạy](../features/run-resume/README.md) | [withCreditsOffAStepRetryAcceptsTheOptionalBodyAndBehavesAsWithoutOne](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/RunResumptionEndpointsIT.java#L59) |
| [Hỗ trợ phía quản trị](../features/support/README.md) | [Kiểm thử](../../admin/src/features/support/kb/ArticleEditorPage.test.tsx#L386) |
| [Danh mục và thẻ xu hướng](../features/trend/README.md) | [Chỉ đọc cả hai thẻ](../../admin/src/features/trend/TrendTaxonomyPage.test.tsx#L69) |
| [Dịch video tiếng Trung](../features/video-translation/README.md) | [aWrongLineCountIsAskedForOnceMoreThenFailsTranslationInvalid](../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/TranslateStepExecutorTest.java#L122) |
| [Lưu và sao chép workflow](../features/workflow-bookmark-fork/README.md) | [savingTwiceAnswersTrueBothTimes](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowBookmarkEndpointsIT.java#L45) |
| [Trình soạn quy trình](../features/workflow-builder/README.md) | [nối bước trên canvas](../../frontend/src/features/workflowBuilder/CanvasEdits.test.tsx#L44) |
| [Kho dữ liệu của quy trình](../features/workflow-data-store/README.md) | [Người khác không thể phân biệt khóa riêng tư với khóa không tồn tại](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowDataStoreRunIT.java#L45) |
| [Gửi kết quả quy trình qua Telegram, email và Slack](../features/workflow-delivery/README.md) | [Gửi văn bản tới cuộc trò chuyện Telegram mặc định của người chạy](../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/DeliveryStepExecutorTest.java#L113) |
| [Bước văn bản, đọc tài liệu và xuất tệp](../features/workflow-document-steps/README.md) | [Văn bản đạt mọi điều kiện được trả nguyên vẹn](../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/TextStepExecutorsTest.java#L50) |
| [Biểu mẫu đầu vào của workflow](../features/workflow-input-form/README.md) | [Nêu từng câu trả lời bị từ chối và không tạo lượt chạy](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowInputFormStartRunIT.java#L64) |
| [Bảng điều khiển vận hành](../features/workflow-operations/README.md) | [API đếm mỗi lượt chạy đúng một lần trong tổng và các nhóm trạng thái](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/AdminRunsEndpointsIT.java#L106) |
| [Lịch chạy workflow](../features/workflow-schedules/README.md) | [listsOnlyTheCallersRowsActiveBySoonestFireThenPausedWithTheWorkflowName](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/SchedulesListIT.java#L50) |
| [Chia sẻ, đánh giá và chuyển workflow](../features/workflow-sharing-reviews/README.md) | [aRecipientOpensTheLinkSignsInAndReturnsWithoutTheKey](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShareEndpointsIT.java#L73) |
| [Ảnh bìa và kết quả mẫu của quy trình](../features/workflow-showcase/README.md) | [Mẫu chỉ hiện kết quả và biến mất khi lượt chạy bị xóa](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowShowcaseIT.java#L72) |
| [Lược đồ tham số của bước workflow](../features/workflow-step-params/README.md) | [Khai báo đầy đủ loại bước và công bố lựa chọn cho loại media](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/StepTypesIT.java#L74) |
| [Tính toán trên bảng và vẽ biểu đồ](../features/workflow-table-steps/README.md) | [So sánh cột số theo giá trị số và yêu cầu mọi bộ lọc cùng đạt](../../backend/modules/workflow/src/test/java/com/flowcortex/workflow/application/TableStepExecutorTest.java#L36) |
| [Phiên bản workflow](../features/workflow-versions/README.md) | [aSecondUnchangedSaveIsOkAndDeduplicated](../../backend/boot/app/src/test/java/com/flowcortex/app/workflow/WorkflowVersionEndpointsIT.java#L44) |
