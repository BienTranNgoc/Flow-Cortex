package com.flowcortex.workflow.application;

import com.flowcortex.media.api.MediaCapability;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.application.vendor.VendorJobLedger;
import com.flowcortex.workflow.application.vendor.VendorJobsProperties;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Every step type the engine can run, listed here rather than discovered: the inline demo
 * types, the dub steps, the template loader, the connector call, the drive read, the two ingest steps, the link
 * download step, and one remote executor per other media capability. Workflow creation rejects any other type.
 */
@Component
public class StepExecutorRegistry {

    private final Map<String, StepExecutor> byType = new LinkedHashMap<>();

    @Autowired
    StepExecutorRegistry(MediaJobs mediaJobs, TranslateStepExecutor translate, TtsStepExecutor tts,
            VendorJobLedger vendorLedger, VendorJobsProperties vendorJobs, WorkflowCallStepExecutor workflowCall,
            LoadTemplateStepExecutor loadTemplate, ConnectorCallStepExecutor connectorCall,
            DriveReadStepExecutor driveRead, IterateStepExecutor iterate, ImageGenStepExecutor imageGen,
            LlmTextStepExecutor llmText, EvaluateCvStepExecutor evaluateCv, RecommendJobsStepExecutor recommendJobs,
            WorkStepExecutors workSteps) {
        this(withWorkSteps(withNestedSteps(withDubSteps(executors(mediaJobs, Clock.systemUTC(), vendorLedger,
                vendorJobs), translate, tts, loadTemplate), workflowCall, connectorCall, driveRead, iterate, imageGen,
                llmText, evaluateCv, recommendJobs), workSteps));
    }

    public StepExecutorRegistry(MediaJobs mediaJobs, Clock clock) {
        this(executors(mediaJobs, clock, null, null));
    }

    StepExecutorRegistry(List<StepExecutor> executors) {
        for (StepExecutor executor : executors) {
            if (byType.putIfAbsent(executor.type(), executor) != null) {
                throw new IllegalStateException("Two executors for step type " + executor.type());
            }
        }
    }

    private static List<StepExecutor> executors(MediaJobs mediaJobs, Clock clock, VendorJobLedger vendorLedger,
            VendorJobsProperties vendorJobs) {
        List<StepExecutor> executors = new ArrayList<>(List.of(new EchoStepExecutor(), new FailStepExecutor()));
        executors.add(new ProviderStepExecutor("generate_script", "product_ad_v1", mediaJobs, clock));
        executors.add(new ProviderStepExecutor("generate_storyboard", "product_ad_storyboard_v1",
                mediaJobs, clock));
        executors.add(new ProviderStepExecutor("generate_speech", "vi_voice_v1", mediaJobs, clock));
        executors.add(new ProviderStepExecutor("generate_keyframe", "vertical_ad_keyframe_v1", mediaJobs, clock,
                vendorLedger, vendorJobs));
        executors.add(new ProviderStepExecutor("generate_video", "vertical_ad_clip_v1", mediaJobs, clock,
                vendorLedger, vendorJobs));
        executors.add(new ProviderStepExecutor("lipsync_video", "vertical_ad_lipsync_v1", mediaJobs, clock,
                vendorLedger, vendorJobs));
        executors.add(new FetchVideoStepExecutor(mediaJobs, clock));
        executors.add(new IngestStepExecutor("ingest_video", "video/", "video", mediaJobs));
        executors.add(new IngestStepExecutor("ingest_image", "image/", "image", mediaJobs));
        Arrays.stream(MediaCapability.values())
                .filter(capability -> capability != MediaCapability.FETCH_VIDEO)
                .map(capability -> new RemoteStepExecutor(capability.value(), mediaJobs, clock))
                .forEach(executors::add);
        return executors;
    }

    private static List<StepExecutor> withDubSteps(List<StepExecutor> executors, StepExecutor translate,
            StepExecutor tts, StepExecutor loadTemplate) {
        executors.add(translate);
        executors.add(tts);
        executors.add(loadTemplate);
        return executors;
    }

    private static List<StepExecutor> withNestedSteps(List<StepExecutor> executors, StepExecutor workflowCall,
            StepExecutor connectorCall, StepExecutor driveRead, StepExecutor iterate, StepExecutor imageGen,
            StepExecutor llmText, StepExecutor evaluateCv, StepExecutor recommendJobs) {
        executors.add(workflowCall);
        executors.add(connectorCall);
        executors.add(driveRead);
        executors.add(iterate);
        executors.add(imageGen);
        executors.add(llmText);
        executors.add(evaluateCv);
        executors.add(recommendJobs);
        return executors;
    }

    private static List<StepExecutor> withWorkSteps(List<StepExecutor> executors, WorkStepExecutors workSteps) {
        executors.addAll(workSteps.all());
        return executors;
    }

    Optional<StepExecutor> find(String type) {
        return Optional.ofNullable(byType.get(type));
    }

    /** An unknown type counts as available: it fails at dispatch with its own message. */
    boolean isAvailable(String type) {
        return find(type).map(StepExecutor::available).orElse(true);
    }

    /** The executor of the first of {@code types} that may not run now, in the order given. */
    Optional<StepExecutor> firstUnavailable(List<String> types) {
        return types.stream().map(this::find).flatMap(Optional::stream)
                .filter(executor -> !executor.available()).findFirst();
    }

    /** Whether every step type a step of {@code type} runs is available; an iterate step also runs its children's type. */
    boolean isAvailable(String type, String config) {
        return IterateStepConfig.effectiveTypes(type, config).stream().allMatch(this::isAvailable);
    }

    /** The types an iterate step may run per item: the closed list, narrowed to those the engine has registered. */
    Set<String> iterateChildTypes() {
        return IterateStepConfig.CHILD_TYPES.stream().filter(byType::containsKey)
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean isRemote(String type) {
        return find(type).map(executor -> executor.mode() == StepExecutor.Mode.REMOTE).orElse(false);
    }

    /** How the engine feeds a step of this type with this config; an unknown type reads a resolved input. */
    StepExecutor.InputPolicy inputPolicy(String type, String config) {
        return find(type).map(executor -> executor.inputPolicy(config)).orElse(StepExecutor.InputPolicy.RESOLVED);
    }

    /** Whether the step type reads an uploaded file, so a workflow using it must start with a media step. */
    boolean usesStoredInput(String type) {
        return find(type).map(executor -> executor.inputPolicy() != StepExecutor.InputPolicy.RESOLVED).orElse(false);
    }

    /** Whether a Ad Video run snapshots its product assets onto this step, whether or not the type needs an upload. */
    public boolean snapshotsRunInputs(String type) {
        return find(type).map(StepExecutor::bindsRunInputs).orElse(false);
    }

    /**
     * Whether step {@code index} of a run whose steps have {@code types} gets the upload stored at run
     * start: only when step 1 takes it, and, after an ingest step 1, not for a stored-input step, which
     * reads the file through {@code outputInputs} instead.
     */
    boolean snapshotsUpload(List<String> types, int index) {
        String type = types.get(index);
        if (!snapshotsRunInputs(type)) {
            return false;
        }
        if (index == 0) {
            return true;
        }
        String first = types.getFirst();
        return snapshotsRunInputs(first) && !(ingestTypes().contains(first) && usesStoredInput(type));
    }

    Set<String> knownTypes() {
        return byType.keySet();
    }

    /** Every registered type that may not run now, sorted; a workflow using one is refused at run start. */
    List<String> unavailableTypes() {
        return byType.values().stream().filter(executor -> !executor.available()).map(StepExecutor::type).sorted()
                .toList();
    }

    Set<String> remoteTypes() {
        return byType.keySet().stream().filter(this::isRemote).collect(Collectors.toUnmodifiableSet());
    }

    /** The step types that copy an uploaded file into their own output. */
    Set<String> ingestTypes() {
        return byType.values().stream().filter(IngestStepExecutor.class::isInstance).map(StepExecutor::type)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The inline step types that read earlier steps' files through {@code outputInputs}. */
    Set<String> outputInputTypes() {
        return byType.values().stream().filter(StepExecutor::readsOutputInputs).map(StepExecutor::type)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The step types whose executor runs on the model the catalog resolves for them. */
    Set<String> modelRoutedTypes() {
        return byType.values().stream().filter(StepExecutor::routesModel).map(StepExecutor::type)
                .collect(Collectors.toUnmodifiableSet());
    }

    Set<String> storedInputTypes() {
        return byType.keySet().stream().filter(this::usesStoredInput).collect(Collectors.toUnmodifiableSet());
    }
}
