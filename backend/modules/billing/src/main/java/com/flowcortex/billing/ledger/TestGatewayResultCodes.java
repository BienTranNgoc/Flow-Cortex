package com.flowcortex.billing.ledger;

import com.flowcortex.billing.ledger.ProviderCodeTables.CodeRule;
import java.util.Map;
import java.util.Optional;

/** What each result code of the test gateway means for a payment's money. */
final class TestGatewayResultCodes {

    private static final Map<String, CodeRule> TABLE = Map.of(
            "pending", new CodeRule(Optional.of(MoneyStatus.PENDING), "none"),
            "paid", new CodeRule(Optional.of(MoneyStatus.SUCCEEDED), "none"),
            "failed", new CodeRule(Optional.of(MoneyStatus.FAILED), "customer"),
            "cancelled", new CodeRule(Optional.of(MoneyStatus.FAILED), "customer"),
            "expired", new CodeRule(Optional.of(MoneyStatus.EXPIRED), "customer"),
            "partially_refunded", new CodeRule(Optional.of(MoneyStatus.PARTIALLY_REFUNDED), "none"),
            "refunded", new CodeRule(Optional.of(MoneyStatus.REFUNDED), "none"));

    private TestGatewayResultCodes() {
    }

    static Map<String, CodeRule> table() {
        return TABLE;
    }
}
