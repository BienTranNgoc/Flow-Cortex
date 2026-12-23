package com.flowcortex.billing.ledger;

import com.flowcortex.billing.ledger.ProviderCodeTables.CodeRule;
import java.util.Map;
import java.util.Optional;

/**
 * The codes of the simulated VietQR provider. {@code pending} states nothing about money, so asking about an
 * open order changes nothing and records no disagreement.
 */
final class VietqrResultCodes {

    private static final Map<String, CodeRule> TABLE = Map.of(
            "paid", new CodeRule(Optional.of(MoneyStatus.SUCCEEDED), "none"),
            "pending", new CodeRule(Optional.empty(), "none"),
            "expired", new CodeRule(Optional.of(MoneyStatus.EXPIRED), "none"));

    private VietqrResultCodes() {
    }

    static Map<String, CodeRule> table() {
        return TABLE;
    }
}
