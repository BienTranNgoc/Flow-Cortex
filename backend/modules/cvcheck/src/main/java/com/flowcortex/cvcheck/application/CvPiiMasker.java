package com.flowcortex.cvcheck.application;

import java.util.regex.Pattern;

/**
 * Replaces the contact details of a CV with fixed placeholders before the text reaches the hosted model: email
 * addresses, phone numbers and web links. A name is not masked: it cannot be told from other capitalised words
 * without a name recogniser, and the model needs the CV's own wording to judge it.
 */
public final class CvPiiMasker {

    /**
     * A number that starts like a phone number (a leading 0, or a country code after +), 9 to 12 digits long, with
     * single spaces, dots or dashes between digits. The validity gate's looser phone pattern also matches date
     * ranges such as "2019 - 2023", which the model needs to read.
     */
    private static final Pattern PHONE = Pattern.compile(
            "(?<![\\d.+])(?:\\+\\d{1,3}[ .-]?|\\(\\+?\\d{1,3}\\)[ .-]?|0)\\d(?:[ .-]?\\d){7,10}(?!\\d)");

    private static final Pattern LINK = Pattern.compile(
            "(?:(?:https?://|www\\.)|(?:github|gitlab|linkedin|behance|facebook)\\.com/)"
                    + "[^\\s<>\"')\\]]*[^\\s<>\"')\\].,;:!?]",
            Pattern.CASE_INSENSITIVE);

    private CvPiiMasker() {
    }

    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String masked = CvValidityGate.EMAIL.matcher(text).replaceAll("[EMAIL_REDACTED]");
        masked = LINK.matcher(masked).replaceAll("[LINK_REDACTED]");
        return PHONE.matcher(masked).replaceAll("[PHONE_REDACTED]");
    }
}
