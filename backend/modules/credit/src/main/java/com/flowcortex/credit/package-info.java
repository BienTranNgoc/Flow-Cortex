/**
 * Credit module: per-user credit wallets, the credit ledger, and the per-step costs
 * charged for workflow runs.
 * <p>
 * This is a Spring Modulith application module. It depends on the user, billing (the payment
 * status event and paid top-ups) and jobs modules only through their public {@code api} ports,
 * plus the shared libraries.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Credit",
        allowedDependencies = {
                "billing :: api",
                "jobs :: api",
                "user :: api",
                "shared :: web",
                "shared :: security"
        }
)
package com.flowcortex.credit;
