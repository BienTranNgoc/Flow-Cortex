package com.flowcortex.chat.tools;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the loop remembers about the tool calls of one turn: how many were made, how many invalid ones each tool
 * made, the result of every call it ran (so an identical call is answered, not run again) and whether the turn
 * already stored its one approval card. One turn runs on one thread, so nothing here is synchronized.
 */
final class ToolTurnState {

    /** Calls the model may make in one turn, whatever their outcome. */
    static final int MAX_CALLS = 12;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private int calls;
    private boolean approvalTaken;
    private final Map<String, Integer> invalidCalls = new HashMap<>();
    private final Map<String, ToolResult> results = new HashMap<>();

    /** Counts one more call; false when the turn is past {@value #MAX_CALLS} calls. */
    boolean admit() {
        return ++calls <= MAX_CALLS;
    }

    int invalidCalls(String tool) {
        return invalidCalls.getOrDefault(tool, 0);
    }

    void recordInvalid(String tool) {
        invalidCalls.merge(tool, 1, Integer::sum);
    }

    boolean approvalTaken() {
        return approvalTaken;
    }

    void takeApproval() {
        approvalTaken = true;
    }

    /** The result of an earlier identical call (same tool, same arguments whatever their key order or spacing). */
    ToolResult earlier(String tool, String argsJson) {
        return results.get(key(tool, argsJson));
    }

    void remember(String tool, String argsJson, ToolResult result) {
        results.put(key(tool, argsJson), result);
    }

    private static String key(String tool, String argsJson) {
        String args = argsJson == null ? "" : argsJson;
        try {
            args = args.isBlank() ? "{}" : canonical(JSON.readTree(args));
        } catch (JacksonException e) {
            // Not JSON: such a call never reaches the cache, the raw text only keeps the key total.
        }
        return tool + "\n" + args;
    }

    private static String canonical(JsonNode node) {
        if (node.isObject()) {
            Map<String, JsonNode> sorted = new TreeMap<>();
            node.properties().forEach(entry -> sorted.put(entry.getKey(), entry.getValue()));
            StringBuilder out = new StringBuilder("{");
            sorted.forEach((name, value) -> {
                if (out.length() > 1) {
                    out.append(',');
                }
                out.append(JSON.writeValueAsString(name)).append(':').append(canonical(value));
            });
            return out.append('}').toString();
        }
        if (node.isArray()) {
            StringBuilder out = new StringBuilder("[");
            for (JsonNode item : node) {
                if (out.length() > 1) {
                    out.append(',');
                }
                out.append(canonical(item));
            }
            return out.append(']').toString();
        }
        return node.toString();
    }
}
