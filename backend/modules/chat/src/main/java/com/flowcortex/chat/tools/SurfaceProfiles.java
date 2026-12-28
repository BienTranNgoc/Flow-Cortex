package com.flowcortex.chat.tools;

import com.flowcortex.llm.api.LlmTool;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** The profile of every surface, checked against the registry once at construction. */
public final class SurfaceProfiles {

    private final ToolRegistry registry;
    private final Map<ChatSurface, SurfaceProfile> bySurface = new EnumMap<>(ChatSurface.class);

    private final Predicate<String> available;

    public SurfaceProfiles(ToolRegistry registry, List<SurfaceProfile> profiles) {
        this(registry, profiles, name -> true);
    }

    /** @param available whether a tool of a profile can be used now; asked on every use */
    SurfaceProfiles(ToolRegistry registry, List<SurfaceProfile> profiles, Predicate<String> available) {
        this.available = available;
        this.registry = registry;
        for (SurfaceProfile profile : profiles) {
            if (bySurface.putIfAbsent(profile.surface(), profile) != null) {
                throw new IllegalArgumentException("surface " + profile.surface() + " has two profiles");
            }
            Set<String> seen = new HashSet<>();
            for (String name : profile.tools()) {
                ToolDescriptor tool = registry.find(name).orElseThrow(() -> new IllegalArgumentException(
                        "profile " + profile.surface() + " names unknown tool '" + name + "'"));
                if (!tool.modelCallable()) {
                    throw new IllegalArgumentException("profile " + profile.surface() + " names tool '" + name
                            + "' that is SERVER_ONLY, so the model may not call it");
                }
                if (!seen.add(name)) {
                    throw new IllegalArgumentException("profile " + profile.surface() + " names tool '" + name
                            + "' twice");
                }
            }
        }
        for (ChatSurface surface : ChatSurface.values()) {
            if (!bySurface.containsKey(surface)) {
                throw new IllegalArgumentException("surface " + surface + " has no profile");
            }
        }
    }

    public SurfaceProfile profile(ChatSurface surface) {
        return bySurface.get(surface);
    }

    /** Whether the model may use the tool on this surface now. */
    boolean offers(ChatSurface surface, String name) {
        return bySurface.get(surface).tools().contains(name) && available.test(name);
    }

    /** The tools offered to the model on this surface, in profile order. */
    public List<LlmTool> declarations(ChatSurface surface) {
        return bySurface.get(surface).tools().stream().filter(available)
                .map(name -> registry.find(name).orElseThrow().declaration()).toList();
    }
}
