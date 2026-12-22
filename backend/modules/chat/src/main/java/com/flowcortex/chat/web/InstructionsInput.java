package com.flowcortex.chat.web;

import com.flowcortex.shared.web.LocalizedMessage;
import java.util.Map;
import java.util.regex.Pattern;

/** Personal instructions that passed the request rules: trimmed, plain line breaks, empty to remove them. */
record InstructionsInput(String text) {

    static final int MAX_CHARS = 1500;

    private static final Pattern LINE_BREAK = Pattern.compile("\\R");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^\\n\\t]]");

    static InstructionsInput of(String raw) {
        if (raw == null) {
            throw refused(new LocalizedMessage("chat.instructions.required", MAX_CHARS));
        }
        String text = CONTROL.matcher(LINE_BREAK.matcher(raw).replaceAll("\n")).replaceAll("").strip();
        if (text.codePointCount(0, text.length()) > MAX_CHARS) {
            throw refused(new LocalizedMessage("chat.instructions.tooLong", MAX_CHARS));
        }
        return new InstructionsInput(text);
    }

    private static ChatProblemException refused(LocalizedMessage reason) {
        return ChatProblemException.validationFailed(Map.of("text", reason));
    }
}
