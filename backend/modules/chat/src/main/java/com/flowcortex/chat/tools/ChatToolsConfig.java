package com.flowcortex.chat.tools;

import com.flowcortex.workflow.api.ComposedVideos;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The chat tool catalogue: what each tool is, how risky, and which surface offers it. To add a tool, add its
 * descriptor here with a risk class, name it in the profile of every surface that may use it, and add its case to
 * {@link ChatTools#call}. A mistake here fails the application at startup.
 */
@Configuration(proxyBeanMethods = false)
class ChatToolsConfig {

    static final String FIND_DESCRIPTION = "Looks up the workflows the member can run: id, name, step types and "
            + "what input each takes (text, image or ad_video).";
    static final String FIND_SCHEMA = "{\"type\":\"OBJECT\",\"properties\":{\"query\":{\"type\":\"STRING\","
            + "\"description\":\"Words describing what the member wants to make; empty lists every workflow.\"}}}";
    static final String PROPOSE_DESCRIPTION = "Shows the member a confirmation card for a workflow. The run starts "
            + "only when the member confirms; this call never starts it. The latest images the member "
            + "attached in the conversation are used automatically.";
    static final String PROPOSE_SCHEMA = "{\"type\":\"OBJECT\",\"properties\":{"
            + "\"workflowId\":{\"type\":\"STRING\",\"description\":\"The id of a workflow from find_workflows.\"},"
            + "\"inputText\":{\"type\":\"STRING\",\"description\":\"The text input, for a workflow whose "
            + "inputKind is text.\"},"
            + "\"values\":{\"type\":\"ARRAY\",\"description\":\"The answers, for a workflow whose inputKind is "
            + "form: one entry per field, named as get_workflow_inputs names it.\",\"items\":{\"type\":\"OBJECT\","
            + "\"properties\":{\"name\":{\"type\":\"STRING\"},\"value\":{\"type\":\"STRING\"}},"
            + "\"required\":[\"name\",\"value\"]}},"
            + "\"adVideo\":{\"type\":\"OBJECT\",\"description\":\"The product, for a workflow whose "
            + "inputKind is ad_video.\",\"properties\":{"
            + "\"productName\":{\"type\":\"STRING\"},\"description\":{\"type\":\"STRING\"},"
            + "\"cta\":{\"type\":\"STRING\"},\"price\":{\"type\":\"STRING\"},\"promotion\":{\"type\":\"STRING\"}}}},"
            + "\"required\":[\"workflowId\"]}";
    static final String STATUS_DESCRIPTION = "Reads the status and step progress of a run the member started.";
    static final String STATUS_SCHEMA = "{\"type\":\"OBJECT\",\"properties\":{\"runId\":{\"type\":\"STRING\","
            + "\"description\":\"The id of a run the member started.\"}},\"required\":[\"runId\"]}";

    static final String MY_RUNS_DESCRIPTION = "Lists the member's most recent runs, newest first: id, workflow name, "
            + "status and start time. At most 20.";
    static final String MY_RUNS_SCHEMA = "{\"type\":\"OBJECT\",\"properties\":{\"status\":{\"type\":\"STRING\","
            + "\"description\":\"Only runs in this status; leave out for every status.\",\"enum\":[\"running\","
            + "\"waiting_approval\",\"completed\",\"error\",\"cancelling\",\"cancelled\"]}}}";
    static final String INPUTS_DESCRIPTION = "Lists what a workflow needs from the member before it can run: each "
            + "input's name, type, whether it is required and what it is for. Call it before proposing a workflow "
            + "whose inputKind is form.";
    static final String INPUTS_SCHEMA = "{\"type\":\"OBJECT\",\"properties\":{\"workflowId\":{\"type\":\"STRING\","
            + "\"description\":\"The id of a workflow from find_workflows.\"}},\"required\":[\"workflowId\"]}";
    static final String ESTIMATE_DESCRIPTION = "Reads how many credits one run of a workflow costs, in total and "
            + "per step.";
    static final String ESTIMATE_SCHEMA = INPUTS_SCHEMA;

    static final String SCRIPT_DESCRIPTION = "Writes the script of a video from the member's words and photos and "
            + "shows it as a card they can edit. Nothing runs and no credits are spent.";
    static final String SCRIPT_SCHEMA = "{\"type\":\"OBJECT\",\"properties\":{"
            + "\"request\":{\"type\":\"STRING\",\"description\":\"What to make, or what to change, in the member's "
            + "own terms.\"},"
            + "\"revise\":{\"type\":\"BOOLEAN\",\"description\":\"True when the member asks to change the current "
            + "script.\"}},\"required\":[\"request\"]}";

    /** Most rounds of tool calls a member chat turn may use; the configured cap can only lower it. */
    static final int MEMBER_CHAT_MAX_ROUNDS = 6;

    /**
     * {@code propose_run} is WRITE and needs approval: it stores a pending card and the turn pauses on it; nothing
     * is spent until the member confirms. The three tools before it are what the model has always been offered
     * and stay first and unchanged.
     */
    static List<ToolDescriptor> builtIn() {
        return List.of(
                new ToolDescriptor(ChatTools.FIND_WORKFLOWS, FIND_DESCRIPTION, FIND_SCHEMA, ToolRisk.READ, false,
                        ToolPermission.MODEL),
                new ToolDescriptor(ChatTools.PROPOSE_RUN, PROPOSE_DESCRIPTION, PROPOSE_SCHEMA, ToolRisk.WRITE,
                        true, ToolPermission.MODEL),
                new ToolDescriptor(ChatTools.RUN_STATUS, STATUS_DESCRIPTION, STATUS_SCHEMA, ToolRisk.READ, false,
                        ToolPermission.MODEL),
                new ToolDescriptor(ChatTools.LIST_MY_RUNS, MY_RUNS_DESCRIPTION, MY_RUNS_SCHEMA, ToolRisk.READ,
                        false, ToolPermission.MODEL),
                new ToolDescriptor(ChatTools.GET_WORKFLOW_INPUTS, INPUTS_DESCRIPTION, INPUTS_SCHEMA,
                        ToolRisk.READ, false, ToolPermission.MODEL),
                new ToolDescriptor(ChatTools.RUN_ESTIMATE, ESTIMATE_DESCRIPTION, ESTIMATE_SCHEMA, ToolRisk.READ,
                        false, ToolPermission.MODEL));
    }

    static List<SurfaceProfile> builtInProfiles() {
        return List.of(new SurfaceProfile(ChatSurface.MEMBER_CHAT,
                List.of(ChatTools.FIND_WORKFLOWS, ChatTools.PROPOSE_RUN, ChatTools.RUN_STATUS,
                        ChatTools.LIST_MY_RUNS, ChatTools.GET_WORKFLOW_INPUTS, ChatTools.RUN_ESTIMATE),
                MEMBER_CHAT_MAX_ROUNDS));
    }

    /** {@link #builtIn()} and the tools that exist only while the feature behind them is on. */
    static List<ToolDescriptor> catalogue() {
        return Stream.concat(builtIn().stream(), Stream.of(new ToolDescriptor(ChatTools.DRAFT_VIDEO_SCRIPT,
                SCRIPT_DESCRIPTION, SCRIPT_SCHEMA, ToolRisk.WRITE, true, ToolPermission.MODEL))).toList();
    }

    /** The surfaces with every tool of {@link #catalogue()} they may offer; the video script tool comes last. */
    static List<SurfaceProfile> catalogueProfiles() {
        return builtInProfiles().stream().map(profile -> new SurfaceProfile(profile.surface(),
                Stream.concat(profile.tools().stream(), Stream.of(ChatTools.DRAFT_VIDEO_SCRIPT)).toList(),
                profile.maxRounds())).toList();
    }

    @Bean
    ToolRegistry toolRegistry() {
        return new ToolRegistry(catalogue());
    }

    @Bean
    SurfaceProfiles surfaceProfiles(ToolRegistry registry, ComposedVideos videos) {
        return new SurfaceProfiles(registry, catalogueProfiles(),
                name -> !ChatTools.DRAFT_VIDEO_SCRIPT.equals(name) || videos.available());
    }

    @Bean
    ToolDecider toolDecider(ToolRegistry registry, SurfaceProfiles profiles) {
        return new ToolDecider(registry, profiles);
    }
}
