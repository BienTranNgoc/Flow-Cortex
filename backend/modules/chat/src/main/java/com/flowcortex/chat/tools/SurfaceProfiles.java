package com.flowcortex.chat.tools;

import com.flowcortex.llm.api.LlmTool;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The profile of every surface, checked against the registry once at construction. */
public final class SurfaceProfiles {

    private final ToolRegistry registry;
    private final Map<ChatSurface, SurfaceProfile> bySurface = new EnumMap<>(ChatSurface.class);

    public SurfaceProfiles(ToolRegistry registry, List<SurfaceProfile> profiles) {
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

    /** The tools offered to the model on this surface, in profile order. */
    public List<LlmTool> declarations(ChatSurface surface) {
        return bySurface.get(surface).tools().stream()
                .map(name -> registry.find(name).orElseThrow().declaration()).toList();
    }
}
