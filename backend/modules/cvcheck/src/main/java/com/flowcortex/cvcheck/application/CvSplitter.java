package com.flowcortex.cvcheck.application;

import com.flowcortex.cvcheck.application.CvDocumentContent.CvItem;
import com.flowcortex.cvcheck.application.CvDocumentContent.CvSection;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Splits the text of a CV into sections and items by fixed rules. Every non-blank line stays, in order, as a section
 * title or inside an item. Lines are normalised to recognise a heading, never in what is kept.
 */
final class CvSplitter {

    // A dash directly before a digit is a minus sign, not a bullet.
    static final Pattern BULLET = Pattern.compile(
            "^\\s*(?:[•●▪■◦○‣∙·➢►✓*]|[–—-](?!\\d)|\\uF0B7|\\uF0A7)\\s*(?=\\S)");

    private static final Pattern NUMBERING = Pattern.compile("^(?:[IVX]{1,4}|\\d{1,2}|[A-H])\\s*[.):/-]\\s*");
    private static final Pattern EDGES = Pattern.compile("^[^\\p{L}]+|[^\\p{L})]+$");
    private static final Pattern CONNECT = Pattern.compile("\\s*(?:&|/|,|\\+|\\bvà\\b|\\band\\b)\\s*",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern ORG = Pattern.compile(
            "congty|tnhh|jsc|ltd|inc|university|truong|daihoc|nganhang|tapdoan|college|bank|group|corp");
    private static final Pattern NOT_IN_CAPS_HEADING = Pattern.compile("[\\d@|,]");
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?;:]$");
    private static final int MAX_HEADING_CHARS = 60;

    private static final Map<String, String> TERMS = new HashMap<>();

    static {
        terms("SUMMARY", "mục tiêu", "mục tiêu nghề nghiệp", "giới thiệu", "giới thiệu bản thân", "tóm tắt",
                "tổng quan", "về tôi", "summary", "professional summary", "profile", "about me", "about", "objective",
                "career objective");
        terms("EXPERIENCE", "kinh nghiệm", "kinh nghiệm làm việc", "kinh nghiệm chuyên môn", "quá trình làm việc",
                "quá trình công tác", "experience", "work experience", "professional experience", "employment",
                "employment history", "work history");
        terms("EDUCATION", "học vấn", "trình độ học vấn", "quá trình học tập", "giáo dục", "đào tạo", "education",
                "academic background");
        terms("SKILLS", "kỹ năng", "kĩ năng", "kỹ năng chuyên môn", "kỹ năng mềm", "các kỹ năng", "skills",
                "technical skills", "key skills", "core competencies", "programming skills");
        terms("PROJECTS", "dự án", "dự án cá nhân", "dự án tiêu biểu", "dự án nổi bật", "projects",
                "personal projects", "selected projects");
        terms("CERTIFICATES", "chứng chỉ", "bằng cấp", "certifications", "certificates", "licenses");
        terms("AWARDS", "giải thưởng", "danh hiệu", "thành tích", "awards", "honors", "achievements",
                "danh hiệu và giải thưởng");
        terms("ACTIVITIES", "hoạt động", "hoạt động ngoại khóa", "hoạt động xã hội", "tình nguyện", "activities",
                "extracurricular activities", "extracurricular activity", "volunteering", "volunteer experience");
        terms("LANGUAGES", "ngoại ngữ", "ngôn ngữ", "languages");
        terms("INTERESTS", "sở thích", "interests", "hobbies");
        terms("REFERENCES", "người tham chiếu", "người giới thiệu", "thông tin tham chiếu", "references");
        terms("CONTACT", "liên hệ", "thông tin liên hệ", "thông tin cá nhân", "contact", "personal information",
                "personal details");
        terms("OTHER", "publications", "presentation", "writing", "thông tin thêm", "additional information",
                "coursework", "links");
    }

    private CvSplitter() {
    }

    private static void terms(String kind, String... names) {
        for (String name : names) {
            TERMS.put(compact(name), kind);
        }
    }

    private static final class Draft {
        final String kind;
        final String title;
        final List<StringBuilder> texts = new ArrayList<>();
        final List<Boolean> bullets = new ArrayList<>();

        Draft(String kind, String title) {
            this.kind = kind;
            this.title = title;
        }
    }

    /** {@code text} uses {@code \n} line breaks. */
    static List<CvSection> split(String text) {
        String[] lines = text.split("\n");
        int[] lengths = Arrays.stream(lines).mapToInt(line -> length(line.strip())).filter(n -> n > 0).sorted()
                .toArray();
        int wide = lengths.length == 0 ? 0 : lengths[(int) (lengths.length * 0.9)];
        Draft header = new Draft("HEADER", "");
        List<Draft> drafts = new ArrayList<>(List.of(header));
        Draft current = header;
        String previous = null;
        int index = 0;
        for (String raw : lines) {
            String line = raw.strip();
            if (line.isEmpty()) {
                previous = null;
                continue;
            }
            String kind = headingKind(Normalizer.normalize(line, Normalizer.Form.NFC), index++);
            if (kind != null) {
                current = new Draft(kind, line);
                drafts.add(current);
                previous = null;
                continue;
            }
            boolean bullet = BULLET.matcher(line).find();
            if (!bullet && previous != null && !current.texts.isEmpty() && wraps(previous, line, wide)
                    && current.texts.getLast().length() + 1 + line.length() <= CvDocumentContent.MAX_ITEM_CHARS) {
                current.texts.getLast().append(' ').append(line);
            } else {
                current.texts.add(new StringBuilder(bullet ? BULLET.matcher(line).replaceFirst("") : line));
                current.bullets.add(bullet);
            }
            previous = line;
        }
        return sections(drafts);
    }

    private static boolean wraps(String previous, String line, int wide) {
        return Character.isLowerCase(line.codePointAt(0))
                || (!SENTENCE_END.matcher(previous).find() && length(previous) >= wide * 0.8);
    }

    private static int length(String line) {
        return Normalizer.normalize(line, Normalizer.Form.NFC).length();
    }

    private static List<CvSection> sections(List<Draft> drafts) {
        boolean noHeading = drafts.size() == 1;
        List<CvSection> out = new ArrayList<>();
        int section = 0;
        int item = 0;
        for (Draft draft : drafts) {
            if (draft.title.isEmpty() && draft.texts.isEmpty()) {
                continue;
            }
            List<CvItem> items = new ArrayList<>();
            for (int i = 0; i < draft.texts.size(); i++) {
                items.add(new CvItem("i" + ++item, draft.bullets.get(i), draft.texts.get(i).toString()));
            }
            out.add(new CvSection("s" + ++section, noHeading ? "OTHER" : draft.kind, draft.title, items));
        }
        return out;
    }

    /** The kind of section this line starts, or null when it is not a heading. */
    private static String headingKind(String line, int index) {
        if (line.length() > MAX_HEADING_CHARS || BULLET.matcher(line).find()) {
            return null;
        }
        String bare = EDGES.matcher(NUMBERING.matcher(line).replaceAll("")).replaceAll("");
        String compact = compact(bare);
        if (compact.isEmpty()) {
            return null;
        }
        if (TERMS.containsKey(compact)) {
            return TERMS.get(compact);
        }
        String[] parts = CONNECT.split(bare);
        if (parts.length > 1 && parts.length <= 4
                && Arrays.stream(parts).allMatch(part -> TERMS.containsKey(compact(part)))) {
            return TERMS.get(compact(parts[0]));
        }
        boolean caps = bare.equals(bare.toUpperCase(Locale.ROOT)) && !bare.equals(bare.toLowerCase(Locale.ROOT));
        int words = bare.split("\\s+").length;
        if (!caps || words > 7) {
            return null;
        }
        String best = TERMS.keySet().stream()
                .filter(term -> term.length() >= 6 && compact.startsWith(term))
                .max((a, b) -> Integer.compare(a.length(), b.length()))
                .orElse(null);
        if (best != null) {
            return TERMS.get(best);
        }
        boolean unknown = index >= 3 && words >= 2 && words <= 6 && !NOT_IN_CAPS_HEADING.matcher(line).find()
                && !ORG.matcher(compact).find();
        return unknown ? "OTHER" : null;
    }

    private static String compact(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .replace('đ', 'd').replace('Đ', 'D').toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
    }
}
