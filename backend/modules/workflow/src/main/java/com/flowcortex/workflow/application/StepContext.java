package com.flowcortex.workflow.application;

import com.flowcortex.credit.api.RateLine;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaOutput;
import com.flowcortex.workflow.api.RunOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * What an executor gets for one step: its identity, the fencing {@code attempt}, the resolved
 * input, the step definition's {@code config} JSON ({@code null} when unset), the input the
 * run step stored when its run started ({@code null} when none) and the options its run was
 * started with.
 *
 * <p>{@code storedOutputs} are recorded as the step's outputs when it completes; an inline executor
 * fills it by storing each object through {@link #store}. {@code itemIndex} is set for an item of an
 * iterate step and {@code null} for every other step. {@code completionRateLines} holds actual-usage
 * rate lines recorded by an executor whose {@link StepExecutor#chargesOnCompletion()} is true.
 */
record StepContext(UUID runId, UUID stepId, int stepOrder, String type, short attempt, String input, String config,
        String storedInput, RunOptions options, List<MediaOutput> storedOutputs, Integer itemIndex,
        List<RateLine> completionRateLines) {

    /** A context with the default run options and nothing stored yet. */
    StepContext(UUID runId, UUID stepId, int stepOrder, String type, short attempt, String input, String config,
            String storedInput) {
        this(runId, stepId, stepOrder, type, attempt, input, config, storedInput, RunOptions.DEFAULTS,
                new ArrayList<>());
    }

    StepContext(UUID runId, UUID stepId, int stepOrder, String type, short attempt, String input, String config,
            String storedInput, RunOptions options, List<MediaOutput> storedOutputs) {
        this(runId, stepId, stepOrder, type, attempt, input, config, storedInput, options, storedOutputs, null);
    }

    StepContext(UUID runId, UUID stepId, int stepOrder, String type, short attempt, String input, String config,
            String storedInput, RunOptions options, List<MediaOutput> storedOutputs, Integer itemIndex) {
        this(runId, stepId, stepOrder, type, attempt, input, config, storedInput, options, storedOutputs, itemIndex,
                new ArrayList<>());
    }

    void recordCompletionRateLines(List<RateLine> lines) {
        if (lines != null && !lines.isEmpty()) {
            completionRateLines.addAll(lines);
        }
    }

    /**
     * Stores {@code bytes} as object {@code name} of this step and adds it to {@link #storedOutputs}; an
     * item of an iterate step stores it as {@code item-<itemIndex>-<attempt>-<name>} under the iterate
     * step's order, so a regenerated attempt never overwrites the earlier one's file.
     * @throws IllegalArgumentException if {@code name} is not a plain file name; nothing is stored or recorded
     * @throws com.flowcortex.media.api.MediaStoreUnavailableException if the store does not take the write
     */
    MediaOutput store(MediaJobs media, String name, String mime, byte[] bytes) {
        String objectName = itemIndex == null ? name : "item-" + itemIndex + "-" + attempt + "-" + name;
        MediaOutput stored = media.putRunObject(runId, stepOrder, objectName, mime, bytes);
        storedOutputs.add(stored);
        return stored;
    }

    /**
     * Stores {@code bytes} as file {@code name} of this step's attempt in the media bucket, where the owner can
     * download it, and adds it to {@link #storedOutputs}; a retry writes its own keys and never overwrites an
     * earlier attempt's file.
     * @throws IllegalArgumentException if {@code name} is not a plain file name or {@code bytes} is empty
     * @throws com.flowcortex.media.api.MediaStoreUnavailableException if the store does not take the write
     */
    MediaOutput storeAttemptOutput(MediaJobs media, String name, String mime, byte[] bytes) {
        MediaOutput stored = media.putStepOutput(runId, stepOrder, attempt, name, mime, bytes);
        storedOutputs.add(stored);
        return stored;
    }
}
