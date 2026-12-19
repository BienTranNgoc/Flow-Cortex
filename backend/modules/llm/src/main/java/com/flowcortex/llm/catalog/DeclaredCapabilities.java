package com.flowcortex.llm.catalog;

import com.flowcortex.llm.api.CapabilityDeclarations;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
class DeclaredCapabilities implements CapabilityDeclarations {

    private volatile Set<String> declared = Set.of();
    private volatile Set<String> modelRouted = Set.of();

    @Override
    public synchronized void declare(Collection<String> capabilities) {
        Set<String> combined = new HashSet<>(declared);
        combined.addAll(capabilities);
        declared = Set.copyOf(combined);
    }

    @Override
    public void declareModelRouted(Collection<String> capabilities) {
        this.modelRouted = Set.copyOf(capabilities);
    }

    Set<String> declared() {
        return declared;
    }

    Set<String> modelRouted() {
        return modelRouted;
    }
}
