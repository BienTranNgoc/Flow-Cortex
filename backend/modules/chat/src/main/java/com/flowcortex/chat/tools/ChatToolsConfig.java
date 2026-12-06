package com.flowcortex.chat.tools;

import java.util.List;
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
            + "what input each takes (text, image or product_video).";
    static final String FIND_SCHEMA = "{\"type\":\"OBJECT\",\"properties\":{\"query\":{\"type\":\"STRING\","
            + "\"description\":\"Words describing what the member wants to make; empty lists every workflow.\"}}}";
    static final String PROPOSE_DESCRIPTION = "Shows the member a confirmation card for a workflow. The run starts "
            + "only when the member confirms; this call never starts it. Images the member attached to "
            + "their message are used automatically.";
    static final String PROPOSE_SCHEMA = "{\"type\":\"OBJECT\",\"properties\":{"
            + "\"workflowId\":{\"type\":\"STRING\",\"description\":\"The id of a workflow from find_workflows.\"},"
            + "\"inputText\":{\"type\":\"STRING\",\"description\":\"The text input, for a workflow whose "
            + "inputKind is text.\"},"
            + "\"productVideo\":{\"type\":\"OBJECT\",\"description\":\"The product, for a workflow whose "
            + "inputKind is product_video.\",\"properties\":{"
            + "\"productName\":{\"type\":\"STRING\"},\"description\":{\"type\":\"STRING\"},"
            + "\"cta\":{\"type\":\"STRING\"},\"price\":{\"type\":\"STRING\"},\"promotion\":{\"type\":\"STRING\"}}}},"
            + "\"required\":[\"workflowId\"]}";
    static final String STATUS_DESCRIPTION = "Reads the status and step progress of a run the member started.";
    static final String STATUS_SCHEMA = "{\"type\":\"OBJECT\",\"properties\":{\"runId\":{\"type\":\"STRING\","
            + "\"description\":\"The id of a run the member started.\"}},\"required\":[\"runId\"]}";

    /** Most rounds of tool calls a member chat turn may use; the configured cap can only lower it. */
    static final int MEMBER_CHAT_MAX_ROUNDS = 6;

    /** {@code propose_run} is WRITE: it stores a pending card but spends nothing until the member confirms. */
    static List<ToolDescriptor> builtIn() {
        return List.of(
                new ToolDescriptor(ChatTools.FIND_WORKFLOWS, FIND_DESCRIPTION, FIND_SCHEMA, ToolRisk.READ, false,
                        true),
                new ToolDescriptor(ChatTools.PROPOSE_RUN, PROPOSE_DESCRIPTION, PROPOSE_SCHEMA, ToolRisk.WRITE,
                        false, true),
                new ToolDescriptor(ChatTools.RUN_STATUS, STATUS_DESCRIPTION, STATUS_SCHEMA, ToolRisk.READ, false,
                        true));
    }

    static List<SurfaceProfile> builtInProfiles() {
        return List.of(new SurfaceProfile(ChatSurface.MEMBER_CHAT,
                List.of(ChatTools.FIND_WORKFLOWS, ChatTools.PROPOSE_RUN, ChatTools.RUN_STATUS),
                MEMBER_CHAT_MAX_ROUNDS));
    }

    @Bean
    ToolRegistry toolRegistry() {
        return new ToolRegistry(builtIn());
    }

    @Bean
    SurfaceProfiles surfaceProfiles(ToolRegistry registry) {
        return new SurfaceProfiles(registry, builtInProfiles());
    }

    @Bean
    ToolPolicy toolPolicy(ToolRegistry registry, SurfaceProfiles profiles) {
        return new ToolPolicy(registry, profiles);
    }
}
