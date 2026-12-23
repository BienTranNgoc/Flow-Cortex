package com.flowcortex.workflow.api;

import com.flowcortex.shared.web.LocalizedMessage;
import java.util.Map;

/**
 * Answers to a workflow's input form, checked as a run start checks them. {@code errors} holds one reason per refused
 * field, keyed {@code values.key}; when it is empty {@code answers} maps the label of each answered field, in form
 * order, to the answer as it is read, and {@code values} holds every field by its key, blank where nothing is answered:
 * a start from them reads what {@code answers} shows, whatever a default has become by then.
 */
public record CheckedAnswers(Map<String, String> answers, Map<String, String> values,
        Map<String, LocalizedMessage> errors) {
}
