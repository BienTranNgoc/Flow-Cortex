package com.flowcortex.chat.tools;

/** Decides whether the model may run a tool it named on a surface. */
public final class ToolPolicy {

    /** ALLOW: run it. NOT_ALLOWED: a real tool this surface does not offer. UNKNOWN: no such tool. */
    public enum Decision {
        ALLOW,
        NOT_ALLOWED,
        UNKNOWN
    }

    private final ToolRegistry registry;
    private final SurfaceProfiles profiles;

    public ToolPolicy(ToolRegistry registry, SurfaceProfiles profiles) {
        this.registry = registry;
        this.profiles = profiles;
    }

    public Decision decide(ChatSurface surface, String name) {
        if (registry.find(name).isEmpty()) {
            return Decision.UNKNOWN;
        }
        return profiles.profile(surface).tools().contains(name) ? Decision.ALLOW : Decision.NOT_ALLOWED;
    }
}
