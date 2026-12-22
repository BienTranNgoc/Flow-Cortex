package com.flowcortex.chat.tools;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Every chat tool, once, with its risk class and its compiled argument schema. A bad registry fails at
 * construction, so the application does not boot.
 */
public final class ToolRegistry {

    /** Names that must never be a tool: a run starts only from a member's click on a confirm card. */
    static final Set<String> FORBIDDEN_NAMES = Set.of("start_run", "run_workflow", "run_start", "execute_run",
            "run_confirm");

    private final Map<String, ToolDescriptor> byName = new LinkedHashMap<>();
    private final Map<String, ParamValidator> validators = new LinkedHashMap<>();

    public ToolRegistry(List<ToolDescriptor> descriptors) {
        for (ToolDescriptor descriptor : descriptors) {
            if (isForbidden(descriptor.name())) {
                throw new IllegalArgumentException("chat tool '" + descriptor.name()
                        + "' is on the forbidden list: a run starts only when the member confirms a card");
            }
            if (byName.putIfAbsent(descriptor.name(), descriptor) != null) {
                throw new IllegalArgumentException("chat tool '" + descriptor.name() + "' is registered twice");
            }
            validators.put(descriptor.name(), ParamValidator.compile(descriptor.name(), descriptor.schemaJson()));
        }
    }

    /** True when {@code name} is one of the names no tool may carry. */
    public static boolean isForbidden(String name) {
        return name != null && FORBIDDEN_NAMES.contains(name.strip().toLowerCase(Locale.ROOT));
    }

    public Optional<ToolDescriptor> find(String name) {
        return Optional.ofNullable(name == null ? null : byName.get(name));
    }

    /** The argument check of a registered tool. */
    public Optional<ParamValidator> validator(String name) {
        return Optional.ofNullable(name == null ? null : validators.get(name));
    }

    public List<ToolDescriptor> all() {
        return List.copyOf(byName.values());
    }
}
