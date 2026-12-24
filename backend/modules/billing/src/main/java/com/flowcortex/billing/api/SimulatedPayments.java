package com.flowcortex.billing.api;

import java.util.UUID;

/** Who may pay with the simulated VietQR transfer. */
public interface SimulatedPayments {

    /** @param member the caller, or null for a guest */
    boolean openTo(UUID member);
}
