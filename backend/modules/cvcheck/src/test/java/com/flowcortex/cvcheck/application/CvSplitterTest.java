package com.flowcortex.cvcheck.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.cvcheck.application.CvDocumentContent.CvItem;
import com.flowcortex.cvcheck.application.CvDocumentContent.CvSection;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** All CV data here is invented. */
class CvSplitterTest {

    private static final String CV = """
            NGUYỄN MINH ANH
            Chuyên viên Marketing
            Email: minhanh.vi@example.com | 0901 000 111
            MỤC TIÊU NGHỀ NGHIỆP
            Mong muốn phát triển trong lĩnh vực truyền thông số.
            KINH NGHIỆM LÀM VIỆC
            CÔNG TY TNHH TRUYỀN THÔNG SAO MAI
            Chuyên viên Marketing, 03/2022 - nay
            - Phụ trách viết bài cho fanpage công ty
            • Lên kế hoạch và triển khai các chiến dịch quảng cáo trên Facebook cho khách hàng
            trong ngành bán lẻ và giáo dục
            HỌC VẤN & CHỨNG CHỈ
            Đại học Kinh tế, 2018 - 2022
            """;

    private static List<String> texts(CvSection section) {
        return section.items().stream().map(CvItem::text).toList();
    }

    private static List<String> kinds(List<CvSection> sections) {
        return sections.stream().map(CvSection::kind).toList();
    }

    /** Every non-blank source line, without its bullet sign, is found in order in the titles and items. */
    private static void keepsEveryLine(String source) {
        StringBuilder kept = new StringBuilder();
        for (CvSection section : CvSplitter.split(source)) {
            kept.append(section.title()).append('\n');
            section.items().forEach(item -> kept.append(item.text()).append('\n'));
        }
        int from = 0;
        for (String raw : source.split("\n")) {
            String line = CvSplitter.BULLET.matcher(raw.strip()).replaceFirst("");
            if (line.isBlank()) {
                continue;
            }
            int at = kept.indexOf(line, from);
            assertThat(at).as("line <%s> kept after offset %d", line, from).isNotNegative();
            from = at + line.length();
        }
    }

    @Test
    void splitsKnownHeadingsAndKeepsContactDetailsInTheHeader() {
        List<CvSection> sections = CvSplitter.split(CV);

        assertThat(kinds(sections)).containsExactly("HEADER", "SUMMARY", "EXPERIENCE", "EDUCATION");
        assertThat(sections.getFirst().title()).isEmpty();
        assertThat(texts(sections.getFirst())).contains("Email: minhanh.vi@example.com | 0901 000 111");
        assertThat(sections.get(3).title()).isEqualTo("HỌC VẤN & CHỨNG CHỈ");
        keepsEveryLine(CV);
    }

    @Test
    void makesAWrappedBulletOneItemAndTurnsTheSignIntoTheFlag() {
        CvSection experience = CvSplitter.split(CV).get(2);

        assertThat(experience.items()).extracting(CvItem::bullet, CvItem::text).contains(
                org.assertj.core.groups.Tuple.tuple(true, "Phụ trách viết bài cho fanpage công ty"),
                org.assertj.core.groups.Tuple.tuple(true,
                        "Lên kế hoạch và triển khai các chiến dịch quảng cáo trên Facebook cho khách hàng "
                                + "trong ngành bán lẻ và giáo dục"));
    }

    @Test
    void givesUniqueIds() {
        Set<String> ids = new HashSet<>();
        List<String> all = new ArrayList<>();
        for (CvSection section : CvSplitter.split(CV)) {
            all.add(section.id());
            section.items().forEach(item -> all.add(item.id()));
        }

        ids.addAll(all);
        assertThat(ids).hasSameSizeAs(all);
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "work experience;EXPERIENCE",
            "Kinh Nghiem Lam Viec;EXPERIENCE",
            "K Ỹ  N Ă N G;SKILLS",
            "G I Ớ I  T H I Ệ U;SUMMARY",
            "II. QUÁ TRÌNH HỌC TẬP:;EDUCATION",
            "2) Projects;PROJECTS",
            "Chứng chỉ:;CERTIFICATES",
            "Awards and Certificates;AWARDS",
            "DỰ ÁN NỔI BẬT;PROJECTS"})
    void recognisesAHeadingAndKeepsItsLineAsTheTitle(String line, String kind) {
        List<CvSection> sections = CvSplitter.split("Vũ Khánh Linh\n" + line + "\nNội dung.");

        assertThat(sections).hasSize(2);
        assertThat(sections.get(1).kind()).isEqualTo(kind);
        assertThat(sections.get(1).title()).isEqualTo(line);
    }

    @Test
    void recognisesADecomposedHeadingAndKeepsItDecomposed() {
        String heading = Normalizer.normalize("KINH NGHIỆM LÀM VIỆC", Normalizer.Form.NFD);

        CvSection section = CvSplitter.split("Vũ Khánh Linh\n" + heading + "\nStudio Mây").get(1);

        assertThat(section.kind()).isEqualTo("EXPERIENCE");
        assertThat(section.title()).isEqualTo(heading);
    }

    @Test
    void makesAnOtherSectionOfAnUnknownCapitalHeadingOnlyAfterTheFirstThreeLines() {
        String cv = "TRẦN VĂN BÌNH\nHÀ NỘI\nbinh@example.com\n"
                + "NHỮNG ĐIỀU TÔI THÍCH\nĐọc sách.\nCÔNG TY ABC\nLÀM VIỆC 2020";

        List<CvSection> sections = CvSplitter.split(cv);

        assertThat(kinds(sections)).containsExactly("HEADER", "OTHER");
        assertThat(sections.get(1).title()).isEqualTo("NHỮNG ĐIỀU TÔI THÍCH");
        assertThat(texts(sections.get(1))).containsExactly("Đọc sách.", "CÔNG TY ABC", "LÀM VIỆC 2020");
        keepsEveryLine(cv);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SAO MAI MEDIA 2019 - 2022", "2019 - SAO MAI MEDIA", "SAO MAI MEDIA |",
            "SAO MAI MEDIA,", "SAO@MAI MEDIA"})
    void keepsACapitalLineWithADigitOrASeparatorAsAnItem(String line) {
        List<CvSection> sections = CvSplitter.split("Vũ Khánh Linh\nHà Nội\nChuyên viên.\n" + line);

        assertThat(sections).hasSize(1);
        assertThat(texts(sections.getFirst())).last().isEqualTo(line);
    }

    @Test
    void keepsADashBeforeADigitAsText() {
        List<CvSection> sections = CvSplitter.split("Vũ Khánh Linh\nSKILLS\n-5% cost.\n–3 ms latency.\n- 5 years.");

        assertThat(sections.get(1).items()).extracting(CvItem::bullet, CvItem::text).containsExactly(
                org.assertj.core.groups.Tuple.tuple(false, "-5% cost."),
                org.assertj.core.groups.Tuple.tuple(false, "–3 ms latency."),
                org.assertj.core.groups.Tuple.tuple(true, "5 years."));
    }

    @Test
    void splitsASidebarLayoutReadColumnByColumn() {
        String cv = """
                Liên hệ
                0902 111 222
                han.sales@example.com
                Kỹ năng
                - Đàm phán
                - Thuyết trình
                PHẠM GIA HÂN
                Nhân viên Kinh doanh
                Mục tiêu nghề nghiệp
                Trở thành trưởng nhóm kinh doanh khu vực.
                """;

        List<CvSection> sections = CvSplitter.split(cv);

        // The name in capitals that follows the sidebar reads as a heading; the member can edit it.
        assertThat(kinds(sections)).containsExactly("CONTACT", "SKILLS", "OTHER", "SUMMARY");
        keepsEveryLine(cv);
    }

    @Test
    void putsACvWithoutHeadingsInOneOtherSectionWithoutATitle() {
        String cv = "Lê Quốc Bảo\n\nBackend developer.\nJava and PostgreSQL.";

        List<CvSection> sections = CvSplitter.split(cv);

        assertThat(sections).hasSize(1);
        assertThat(sections.getFirst().kind()).isEqualTo("OTHER");
        assertThat(sections.getFirst().title()).isEmpty();
        assertThat(texts(sections.getFirst()))
                .containsExactly("Lê Quốc Bảo", "Backend developer.", "Java and PostgreSQL.");
    }

    @Test
    void neverJoinsAnItemPastItsLimit() {
        String line = "a".repeat(3_000);

        List<CvSection> sections = CvSplitter.split(line + "\n" + line);

        assertThat(sections.getFirst().items()).hasSize(2);
    }
}
