package com.flowcortex.cvcheck.application;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** The editable part of a CV document: what a save replaces and a version keeps. */
public record CvDocumentContent(List<CvSection> sections, List<CvSuggestionState> states) {

    static final int MAX_TEXT_CHARS = 60_000;
    static final int MAX_SECTIONS = 100;
    static final int MAX_ITEMS = 1_000;
    static final int MAX_ITEM_CHARS = 5_000;
    static final int MAX_TITLE_CHARS = 200;

    static final Set<String> KINDS = Set.of("HEADER", "SUMMARY", "EXPERIENCE", "EDUCATION", "SKILLS", "PROJECTS",
            "CERTIFICATES", "AWARDS", "ACTIVITIES", "LANGUAGES", "INTERESTS", "REFERENCES", "CONTACT", "OTHER");

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    public record CvSection(
            @Schema(requiredMode = RequiredMode.REQUIRED) String id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String kind,
            @Schema(requiredMode = RequiredMode.REQUIRED) String title,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<CvItem> items) {
    }

    public record CvItem(
            @Schema(requiredMode = RequiredMode.REQUIRED) String id,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean bullet,
            @Schema(requiredMode = RequiredMode.REQUIRED) String text) {
    }

    /** {@code APPLIED} or {@code REJECTED}; a suggestion without a state is pending. */
    public record CvSuggestionState(
            @Schema(requiredMode = RequiredMode.REQUIRED) String suggestionId,
            @Schema(requiredMode = RequiredMode.REQUIRED) String status,
            @Schema(types = {"string", "null"}) String itemId,
            @Schema(types = {"string", "null"}) String before,
            @Schema(types = {"string", "null"}) String after) {
    }

    /** Text without control characters other than a line break or a tab. */
    static String clean(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\t' || !Character.isISOControl(c)) {
                out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * The content as it may be stored: cleaned, within the limits, with unique well-formed ids.
     *
     * @throws CvCheckProblem 400 {@code cv-document-invalid}
     */
    static CvDocumentContent checked(List<CvSection> sections, List<CvSuggestionState> states,
            Set<String> suggestionIds) {
        require(sections != null && sections.size() <= MAX_SECTIONS);
        Set<String> ids = new HashSet<>();
        List<CvSection> cleanSections = new ArrayList<>();
        int items = 0;
        int chars = 0;
        for (CvSection section : sections) {
            require(section != null && newId(ids, section.id()) && section.kind() != null
                    && KINDS.contains(section.kind()) && section.title() != null && section.items() != null);
            String title = clean(section.title());
            require(title.length() <= MAX_TITLE_CHARS);
            chars += title.length();
            items += section.items().size();
            require(items <= MAX_ITEMS);
            List<CvItem> cleanItems = new ArrayList<>();
            for (CvItem item : section.items()) {
                require(item != null && newId(ids, item.id()) && item.text() != null);
                String text = clean(item.text());
                require(text.length() <= MAX_ITEM_CHARS);
                chars += text.length();
                require(chars <= MAX_TEXT_CHARS);
                cleanItems.add(new CvItem(item.id(), item.bullet(), text));
            }
            require(chars <= MAX_TEXT_CHARS);
            cleanSections.add(new CvSection(section.id(), section.kind(), title, cleanItems));
        }
        return new CvDocumentContent(cleanSections, checkedStates(states, suggestionIds));
    }

    private static List<CvSuggestionState> checkedStates(List<CvSuggestionState> states, Set<String> suggestionIds) {
        if (states == null) {
            return List.of();
        }
        Set<String> seen = new HashSet<>();
        List<CvSuggestionState> out = new ArrayList<>();
        for (CvSuggestionState state : states) {
            require(state != null && state.suggestionId() != null && suggestionIds.contains(state.suggestionId())
                    && seen.add(state.suggestionId()));
            if ("REJECTED".equals(state.status())) {
                out.add(new CvSuggestionState(state.suggestionId(), "REJECTED", null, null, null));
                continue;
            }
            require("APPLIED".equals(state.status()) && state.itemId() != null && ID.matcher(state.itemId()).matches()
                    && state.before() != null && state.after() != null);
            String before = clean(state.before());
            String after = clean(state.after());
            require(before.length() <= MAX_ITEM_CHARS && after.length() <= MAX_ITEM_CHARS);
            out.add(new CvSuggestionState(state.suggestionId(), "APPLIED", state.itemId(), before, after));
        }
        return out;
    }

    private static boolean newId(Set<String> seen, String id) {
        return id != null && ID.matcher(id).matches() && seen.add(id);
    }

    private static void require(boolean condition) {
        if (!condition) {
            throw CvCheckProblem.documentInvalid();
        }
    }
}
