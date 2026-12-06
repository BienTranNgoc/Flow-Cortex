package com.flowcortex.chat.tools;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Every chat tool, once, with its risk class. A bad registry fails at construction, so the application does not boot. */
public final class ToolRegistry {

    private final Map<String, ToolDescriptor> byName = new LinkedHashMap<>();

    public ToolRegistry(List<ToolDescriptor> descriptors) {
        for (ToolDescriptor descriptor : descriptors) {
            if (byName.putIfAbsent(descriptor.name(), descriptor) != null) {
                throw new IllegalArgumentException("chat tool '" + descriptor.name() + "' is registered twice");
            }
        }
    }

    public Optional<ToolDescriptor> find(String name) {
        return Optional.ofNullable(name == null ? null : byName.get(name));
    }

    public List<ToolDescriptor> all() {
        return List.copyOf(byName.values());
    }
}
