package com.flowcortex.workflow.api;

import java.util.List;
import java.util.UUID;

/**
 * A workflow as the chat assistant sees it. {@code inputKind} is {@code text}, {@code image}, {@code document} (which
 * chat cannot supply), {@code ad_video} or {@code form}, whose fields are {@code inputFields} (empty for every other
 * kind); {@code estimatedCredits} is {@code null} while credits are switched off.
 */
public record ChatWorkflowView(UUID id, String name, List<String> stepTypes, String inputKind,
        Long estimatedCredits, List<InputField> inputFields) {

    public ChatWorkflowView(UUID id, String name, List<String> stepTypes, String inputKind, Long estimatedCredits) {
        this(id, name, stepTypes, inputKind, estimatedCredits, List.of());
    }
}
