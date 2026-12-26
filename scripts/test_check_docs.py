import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from check_docs import check


def write_diagram(feature: Path, stem: str, puml: str = "@startuml\n@enduml\n", svg: str = "<svg/>"):
    source = feature / "diagrams/source" / f"{stem}.puml"
    image = feature / "diagrams/images" / f"{stem}.svg"
    source.parent.mkdir(parents=True, exist_ok=True)
    image.parent.mkdir(parents=True, exist_ok=True)
    source.write_text(puml, encoding="utf-8")
    image.write_text(svg, encoding="utf-8")
    return source, image


class DocumentationTest(unittest.TestCase):
    def setUp(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name).resolve()
        self.docs = self.root / "docs"
        self.feature = self.docs / "features/demo"
        self.page = self.feature / "README.md"
        self.testing = self.feature / "testing.md"
        self.index = self.docs / "README.md"

        self.use_case_source, self.use_case_image = write_diagram(self.feature, "use-case")
        self.source, self.image = write_diagram(self.feature, "activity")
        self.sequence_source, self.sequence_image = write_diagram(self.feature, "sequence")

        self.index.write_text("[demo](features/demo/README.md#demo)\n", encoding="utf-8")
        self.page.write_text(
            "# Demo\n\n"
            "## UC-DEMO-01 — Thực hiện thao tác mẫu\n\n"
            "- **Tác nhân** — Thành viên.\n"
            "- **Điều kiện trước** — Đã đăng nhập.\n"
            "- **Luồng chính** — Gửi yêu cầu mẫu.\n"
            "- **Luồng thay thế** — Hủy trước khi gửi.\n"
            "- **Ngoại lệ** — Dữ liệu sai trả 400.\n"
            "- **Kết quả** — Lưu kết quả. [DEMO-UT-01](testing.md#demo-ut-01)\n\n"
            "## Sơ đồ\n\n"
            "- [Use Case](diagrams/images/use-case.svg) · [Nguồn Use Case](diagrams/source/use-case.puml)\n"
            "- [Activity](diagrams/images/activity.svg) · [Nguồn Activity](diagrams/source/activity.puml)\n"
            "- [Sequence](diagrams/images/sequence.svg) · [Nguồn Sequence](diagrams/source/sequence.puml)\n",
            encoding="utf-8",
        )
        self.testing.write_text(
            "# Kiểm thử Demo\n\n"
            "Danh mục ca kiểm thử cho [UC-DEMO-01](README.md#uc-demo-01--thực-hiện-thao-tác-mẫu).\n\n"
            "## Unit\n\n"
            "### DEMO-UT-01\n\n"
            "- **UC** — [UC-DEMO-01](README.md#uc-demo-01--thực-hiện-thao-tác-mẫu)\n"
            "- **Mục tiêu** — Kiểm tra quy tắc mẫu.\n"
            "- **Assertion** — [test](../../../test.py#L1)\n",
            encoding="utf-8",
        )
        (self.root / "test.py").write_text("def test_demo(): pass\n", encoding="utf-8")

    def test_complete_feature(self):
        self.assertEqual(list(check(self.root)), [])

    def test_multipart_ids_suffixed_diagrams_and_optional_sections(self):
        extra = self.docs / "features/workflow-versions"
        write_diagram(extra, "use-case")
        write_diagram(extra, "activity-save")
        write_diagram(extra, "rollback-activity")
        write_diagram(extra, "sequence-save")
        write_diagram(extra, "rollback-sequence")
        write_diagram(extra, "domain-class")

        self.index.write_text(
            "[demo](features/demo/README.md#demo)\n"
            "[versions](features/workflow-versions/README.md#phiên-bản-workflow)\n",
            encoding="utf-8",
        )
        (extra / "README.md").write_text(
            "# Phiên bản workflow\n\n"
            "## Quy tắc chung\n\n"
            "Tiêu đề nghiệp vụ không phải UC vẫn hợp lệ.\n\n"
            "## UC-WF-VER-01 — Xem danh sách phiên bản\n\n"
            "- **Tác nhân** — Thành viên.\n"
            "- **Điều kiện trước** — Xem được workflow.\n"
            "- **Luồng chính** — Mở danh sách phiên bản.\n"
            "- **Luồng thay thế** — Danh sách rỗng.\n"
            "- **Ngoại lệ** — Không tìm thấy trả 404.\n"
            "- **Kết quả** — Hiển thị các phiên bản. [WF-VER-UT-01](testing.md)\n\n"
            "## Nhóm thao tác lưu\n\n"
            "### UC-WF-STEP-PARAM-02 — Kiểm tra tham số bước\n\n"
            "- **Tác nhân** — Chủ sở hữu.\n"
            "- **Điều kiện trước** — Đang sửa nháp.\n"
            "- **Luồng chính** — Kiểm tra cấu hình bước.\n"
            "- **Luồng thay thế** — Giữ tham số mặc định.\n"
            "- **Ngoại lệ** — Khóa lạ trả 400.\n"
            "- **Kết quả** — Lưu bước hợp lệ. [WF-STEP-PARAM-IT-02](testing.md)\n\n"
            "## Sơ đồ\n\n"
            "- [Use Case](diagrams/images/use-case.svg) · [Nguồn](diagrams/source/use-case.puml)\n"
            "- [Activity lưu](diagrams/images/activity-save.svg) · [Nguồn](diagrams/source/activity-save.puml)\n"
            "- [Activity khôi phục](diagrams/images/rollback-activity.svg) · [Nguồn](diagrams/source/rollback-activity.puml)\n"
            "- [Sequence lưu](diagrams/images/sequence-save.svg) · [Nguồn](diagrams/source/sequence-save.puml)\n"
            "- [Sequence khôi phục](diagrams/images/rollback-sequence.svg) · [Nguồn](diagrams/source/rollback-sequence.puml)\n"
            "- [Class](diagrams/images/domain-class.svg) · [Nguồn](diagrams/source/domain-class.puml)\n",
            encoding="utf-8",
        )
        (extra / "testing.md").write_text(
            "# Kiểm thử phiên bản\n\n"
            "Liên kết chéo [UC-DEMO-01](../demo/README.md#uc-demo-01--thực-hiện-thao-tác-mẫu) và "
            "[UC-WF-VER-01](README.md#uc-wf-ver-01--xem-danh-sách-phiên-bản).\n\n"
            "## Unit\n\n"
            "- **WF-VER-UT-01 · UC-WF-VER-01.** Đọc danh sách. [test](../../../test.py#L1)\n\n"
            "## Integration\n\n"
            "| Mã | UC | Mục tiêu | Bằng chứng |\n"
            "|---|---|---|---|\n"
            "| WF-STEP-PARAM-IT-02 | [UC-WF-STEP-PARAM-02](README.md#uc-wf-step-param-02--kiểm-tra-tham-số-bước) | Kiểm tra khóa | [test](../../../test.py#L1) |\n\n"
            "## Nghiệm thu thủ công\n\n"
            "- **WF-VER-MT-01 · UC-WF-VER-01.** Kiểm tra hiển thị ở 375 px.\n",
            encoding="utf-8",
        )
        self.assertEqual(list(check(self.root)), [])

    def test_unindexed_feature_and_missing_image(self):
        self.index.write_text("", encoding="utf-8")
        self.image.unlink()
        errors = list(check(self.root))
        for reason in ("not indexed", "missing SVG", "missing target"):
            self.assertTrue(any(reason in error for error in errors), errors)

    def test_anchor_and_test_line(self):
        self.index.write_text("[demo](features/demo/README.md#absent)\n", encoding="utf-8")
        (self.root / "test.py").write_text("", encoding="utf-8")
        errors = list(check(self.root))
        for reason in ("missing anchor", "invalid line range"):
            self.assertTrue(any(reason in error for error in errors), errors)

    def test_invalid_image_and_unlinked_source(self):
        self.image.write_text("<broken>", encoding="utf-8")
        self.sequence_image.write_text("<svg>Syntax Error?</svg>", encoding="utf-8")
        self.page.write_text(
            self.page.read_text(encoding="utf-8").replace(
                " · [Nguồn Activity](diagrams/source/activity.puml)", ""
            ),
            encoding="utf-8",
        )
        errors = list(check(self.root))
        for reason in ("not linked", "invalid SVG"):
            self.assertTrue(any(reason in error for error in errors), errors)

    def test_missing_required_files(self):
        self.testing.unlink()
        empty_feature = self.docs / "features/empty"
        empty_feature.mkdir(parents=True)
        errors = list(check(self.root))
        for reason in ("missing testing.md", "missing README.md"):
            self.assertTrue(any(reason in error for error in errors), errors)

    def test_missing_spec_sections(self):
        self.page.write_text(
            "# Demo\n\n"
            "## UC-DEMO-01 — Thiếu mục đặc tả\n\n"
            "- **Tác nhân** — Thành viên.\n"
            "- **Luồng chính** — Thực hiện.\n"
            "- **Luồng thay thế** — Hủy.\n"
            "- **Kết quả** — Xong.\n\n"
            "## Sơ đồ\n\n"
            "- [Use Case](diagrams/images/use-case.svg) · [Nguồn](diagrams/source/use-case.puml)\n"
            "- [Activity](diagrams/images/activity.svg) · [Nguồn](diagrams/source/activity.puml)\n"
            "- [Sequence](diagrams/images/sequence.svg) · [Nguồn](diagrams/source/sequence.puml)\n",
            encoding="utf-8",
        )
        self.testing.write_text(
            "# Kiểm thử Demo\n\n"
            "## Unit\n\n"
            "### DEMO-UT-01\n\n"
            "Thiếu UC và thiếu liên kết assertion.\n",
            encoding="utf-8",
        )
        errors = list(check(self.root))
        for reason in (
            "missing UC field: Điều kiện trước",
            "missing UC field: Ngoại lệ",
            "missing test link",
            "missing README link",
            "missing UC reference",
            "missing assertion link or manual status",
        ):
            self.assertTrue(any(reason in error for error in errors), errors)

    def test_missing_uc_section_and_empty_testing(self):
        self.page.write_text(
            "# Demo\n\n"
            "## Quy tắc nghiệp vụ\n\n"
            "Chỉ có quy tắc, không có UC.\n\n"
            "## Sơ đồ\n\n"
            "- [Use Case](diagrams/images/use-case.svg) · [Nguồn](diagrams/source/use-case.puml)\n"
            "- [Activity](diagrams/images/activity.svg) · [Nguồn](diagrams/source/activity.puml)\n"
            "- [Sequence](diagrams/images/sequence.svg) · [Nguồn](diagrams/source/sequence.puml)\n",
            encoding="utf-8",
        )
        self.testing.write_text(
            "# Kiểm thử Demo\n\n"
            "Xem [đặc tả](README.md).\n",
            encoding="utf-8",
        )
        errors = list(check(self.root))
        for reason in ("missing UC section", "missing test cases"):
            self.assertTrue(any(reason in error for error in errors), errors)

    def test_duplicate_uc_and_test_case_ids(self):
        other = self.docs / "features/other"
        write_diagram(other, "use-case")
        write_diagram(other, "activity")
        write_diagram(other, "sequence")
        self.index.write_text(
            "[demo](features/demo/README.md#demo)\n"
            "[other](features/other/README.md#other)\n",
            encoding="utf-8",
        )
        (other / "README.md").write_text(
            self.page.read_text(encoding="utf-8").replace("# Demo", "# Other"),
            encoding="utf-8",
        )
        (other / "testing.md").write_text(
            self.testing.read_text(encoding="utf-8"),
            encoding="utf-8",
        )
        errors = list(check(self.root))
        for reason in ("duplicate UC ID", "duplicate test case ID"):
            self.assertTrue(any(reason in error for error in errors), errors)

    def test_invalid_id_references_via_links_and_text(self):
        self.page.write_text(
            self.page.read_text(encoding="utf-8")
            + "\n## UC-DEMO-02 — Hủy thao tác\n\n"
            "- **Tác nhân** — Thành viên.\n"
            "- **Điều kiện trước** — Có lượt chạy.\n"
            "- **Luồng chính** — Hủy.\n"
            "- **Luồng thay thế** — Giữ lại.\n"
            "- **Ngoại lệ** — Đã xong trả 409.\n"
            "- **Kết quả** — Đã hủy. [DEMO-UT-99](testing.md) · [DEMO-UT-01](testing.md#demo-ut-02)\n",
            encoding="utf-8",
        )
        self.testing.write_text(
            "# Kiểm thử Demo\n\n"
            "Liên kết [UC-DEMO-99](README.md) và [UC-DEMO-01](README.md#uc-demo-02--hủy-thao-tác).\n\n"
            "## Unit\n\n"
            "### DEMO-UT-01\n\n"
            "- **UC** — UC-DEMO-88\n"
            "- **Assertion** — [test](../../../test.py#L1)\n\n"
            "### DEMO-UT-02\n\n"
            "- **UC** — [UC-DEMO-02](README.md#uc-demo-02--hủy-thao-tác)\n"
            "- **Assertion** — [test](../../../test.py#L1)\n",
            encoding="utf-8",
        )
        errors = list(check(self.root))
        for reason in (
            "unknown test case reference: DEMO-UT-99",
            "mismatched test case anchor: DEMO-UT-01",
            "unknown UC reference: UC-DEMO-99",
            "mismatched UC anchor: UC-DEMO-01",
            "UC-DEMO-88 (unknown UC reference)",
        ):
            self.assertTrue(any(reason in error for error in errors), errors)

    def test_missing_uml_types_orphan_svg_and_invalid_puml(self):
        self.sequence_source.unlink()
        self.sequence_image.unlink()
        orphan = self.feature / "diagrams/images/orphan.svg"
        orphan.write_text("<svg/>", encoding="utf-8")
        self.use_case_source.write_text("actor Member\n", encoding="utf-8")
        errors = list(check(self.root))
        for reason in (
            "missing UML type: sequence",
            "missing PlantUML source",
            "invalid PlantUML source",
        ):
            self.assertTrue(any(reason in error for error in errors), errors)

    def test_legacy_pv_rejected_and_technical_names_allowed(self):
        legacy = self.docs / "features/product-video"
        write_diagram(
            legacy,
            "use-case",
            puml='@startuml\nusecase "UC-PV-01\\nTạo video" as Start\n@enduml\n',
        )
        write_diagram(legacy, "activity")
        write_diagram(legacy, "sequence")
        write_diagram(
            legacy,
            "domain-class",
            puml="@startuml\nclass ProductVideoInput\n@enduml\n",
        )
        self.index.write_text(
            "[demo](features/demo/README.md#demo)\n"
            "[legacy](features/product-video/README.md#uc-pv-01--tạo-video)\n",
            encoding="utf-8",
        )
        (legacy / "README.md").write_text(
            "# Tạo video quảng cáo\n\n"
            "## UC-PV-01 — Tạo video\n\n"
            "- **Tác nhân** — Thành viên.\n"
            "- **Điều kiện trước** — Đã đăng nhập.\n"
            "- **Luồng chính** — Khởi chạy.\n"
            "- **Luồng thay thế** — Sửa kịch bản.\n"
            "- **Ngoại lệ** — Thiếu ảnh trả 400.\n"
            "- **Kết quả** — Có video. [PV-UT-01](testing.md#pv-ut-01)\n\n"
            "- [Use Case](diagrams/images/use-case.svg) · [Nguồn](diagrams/source/use-case.puml)\n"
            "- [Activity](diagrams/images/activity.svg) · [Nguồn](diagrams/source/activity.puml)\n"
            "- [Sequence](diagrams/images/sequence.svg) · [Nguồn](diagrams/source/sequence.puml)\n"
            "- [Class](diagrams/images/domain-class.svg) · [Nguồn](diagrams/source/domain-class.puml)\n",
            encoding="utf-8",
        )
        (legacy / "testing.md").write_text(
            "# Kiểm thử\n\n"
            "### PV-UT-01\n\n"
            "- **UC** — [UC-PV-01](README.md#uc-pv-01--tạo-video)\n"
            "- **Assertion** — [test](../../../test.py#L1)\n",
            encoding="utf-8",
        )
        errors = list(check(self.root))
        for reason in (
            "legacy PV directory",
            "legacy PV path",
            "legacy PV anchor",
            "legacy PV identifier",
            "legacy PV class name",
        ):
            self.assertTrue(any(reason in error for error in errors), errors)

    def test_technical_product_video_identifiers_allowed(self):
        self.page.write_text(
            self.page.read_text(encoding="utf-8")
            + "\n## Quy tắc kỹ thuật\n\n"
            "Giữ nguyên `productVideoEnabled`, `AdVideoInput`, `product_ad_v1`, "
            "`V2026.10.17.002__product_video_visual_storyboard.sql` và "
            "`theFixedProductVideoWorkflowIs409`.\n",
            encoding="utf-8",
        )
        self.assertEqual(list(check(self.root)), [])

    def test_private_docs_dependency_rejected(self):
        private_plan = self.root / "private_docs/plan.md"
        private_plan.parent.mkdir(parents=True)
        private_plan.write_text("# Plan\n", encoding="utf-8")
        self.page.write_text(
            self.page.read_text(encoding="utf-8")
            + "\nXem [kế hoạch](../../../private_docs/plan.md) và `private_docs/notes.md`.\n",
            encoding="utf-8",
        )
        self.sequence_source.write_text(
            "@startuml\n' private_docs/plan.md\n@enduml\n",
            encoding="utf-8",
        )
        errors = list(check(self.root))
        private_errors = [error for error in errors if "private_docs dependency" in error]
        self.assertEqual(len(private_errors), 3, errors)
