package com.flowcortex.film.domain;

import java.util.Arrays;
import java.util.Optional;

/** What a member confirms when a picture shows a real person. The page shows the same words and sends them back. */
public enum PeopleConsent {
    VI("vi", "Tôi được phép dùng hình ảnh của người này, và người này đã đủ 18 tuổi."),
    EN("en", "I have permission to use this person's likeness, and this person is at least 18 years old.");

    private final String language;
    private final String text;

    PeopleConsent(String language, String text) {
        this.language = language;
        this.text = text;
    }

    public String language() {
        return language;
    }

    public String text() {
        return text;
    }

    /** The consent whose words were confirmed; empty for any other text, so that no other one is ever stored. */
    public static Optional<PeopleConsent> confirmed(String language, String text) {
        return Arrays.stream(values())
                .filter(consent -> consent.language.equals(language) && consent.text.equals(text))
                .findFirst();
    }
}
