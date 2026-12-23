package com.flowcortex.workflow.api;

import java.math.BigDecimal;
import java.util.List;

/**
 * One field of the form a run of a workflow is started with. {@code key} is what a step names in
 * {@code {input:key}}. {@code type} is {@code short_text}, {@code long_text}, {@code number}, {@code yes_no},
 * {@code choice}, {@code date}, {@code link} or {@code file}. {@code defaultValue} is written the way a member would
 * type it ({@code yes}/{@code no} for a yes-or-no field) and is null for none; a file has none.
 * {@code maxLength} limits a text, {@code min} and {@code max} a number, {@code options} lists a choice; each is null
 * (or empty) for the other types and where no limit was set.
 */
public record InputField(String key, String label, String help, String type, boolean required, String defaultValue,
        Integer maxLength, BigDecimal min, BigDecimal max, List<String> options) {

    public static final String SHORT_TEXT = "short_text";
    public static final String LONG_TEXT = "long_text";
    public static final String NUMBER = "number";
    public static final String YES_NO = "yes_no";
    public static final String CHOICE = "choice";
    public static final String DATE = "date";
    public static final String LINK = "link";
    public static final String FILE = "file";

    public InputField {
        options = options == null ? List.of() : List.copyOf(options);
    }

    /** Whether the field's answer is an uploaded file. */
    public boolean takesFile() {
        return FILE.equals(type);
    }
}
