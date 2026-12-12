package com.flowcortex.chat.tools;

import java.util.List;

/**
 * What one surface lets the model do.
 *
 * @param tools the allowed tool names, in the order they are offered to the model
 * @param maxRounds the most rounds of tool calls in one turn
 */
public record SurfaceProfile(ChatSurface surface, List<String> tools, int maxRounds) {

    public SurfaceProfile {
        if (surface == null) {
            throw new IllegalArgumentException("a surface profile needs a surface");
        }
        tools = List.copyOf(tools);
        if (maxRounds < 1) {
            throw new IllegalArgumentException("profile " + surface + " needs at least one tool round");
        }
    }
}
