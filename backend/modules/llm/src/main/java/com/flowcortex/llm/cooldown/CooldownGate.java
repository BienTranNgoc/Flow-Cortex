package com.flowcortex.llm.cooldown;

import com.flowcortex.llm.api.LlmCooldown;
import com.flowcortex.llm.api.LlmCooldowns;
import com.flowcortex.llm.gateway.ModelVendor;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What the gateway asks about cooldowns. With {@code enabled} false it answers "nothing cooling" and runs no
 * store statement; otherwise it forwards to the store, which fails open. A trip writes one WARN line that
 * carries no prompt, answer or key.
 */
public class CooldownGate implements LlmCooldowns {

    private static final Logger LOG = LoggerFactory.getLogger(CooldownGate.class);

    private final boolean enabled;

    private final PostgresCooldownStore store;

    /** {@code store} may be null only when {@code properties} switch cooldowns off. */
    public CooldownGate(CooldownProperties properties, PostgresCooldownStore store) {
        this.enabled = properties.enabled();
        this.store = enabled ? Objects.requireNonNull(store, "store") : null;
    }

    public boolean enabled() {
        return enabled;
    }

    /** The members of {@code models} that are cooling now. */
    public Set<String> coolingAmong(Collection<String> models) {
        return enabled ? store.coolingAmong(models) : Set.of();
    }

    /** Counts a model fault; {@code reason} is the failure kind in lower case, such as {@code timeout}. */
    public void recordFailure(String model, ModelVendor vendor, String reason) {
        if (!enabled) {
            return;
        }
        PostgresCooldownStore.Trip trip = store.recordFailure(model, vendor, reason);
        if (trip.tripped()) {
            LOG.warn("llm.cooldown.started vendor={} model={} until={} reason={}", vendor.tag(), model, trip.until(),
                    reason);
        }
    }

    @Override
    public List<LlmCooldown> active() {
        return enabled ? store.active() : List.of();
    }
}
