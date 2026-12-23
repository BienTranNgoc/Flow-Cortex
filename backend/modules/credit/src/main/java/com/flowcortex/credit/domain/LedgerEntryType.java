package com.flowcortex.credit.domain;

import java.util.Arrays;
import java.util.List;

/** What a ledger entry is to the member who reads it. Credit bought through either top-up is a purchase. */
public enum LedgerEntryType {
    GIFT(CreditLedgerEntry.GRANT),
    CHARGE(CreditLedgerEntry.DEBIT),
    REFUND(CreditLedgerEntry.REFUND),
    ADJUSTMENT(CreditLedgerEntry.ADJUSTMENT),
    PURCHASE(CreditLedgerEntry.PURCHASE, CreditLedgerEntry.TOPUP),
    REVERSAL(CreditLedgerEntry.REVERSAL),
    PLAN(CreditLedgerEntry.PLAN),
    EXPIRY(CreditLedgerEntry.EXPIRY);

    private final List<String> kinds;

    LedgerEntryType(String... kinds) {
        this.kinds = List.of(kinds);
    }

    /** The stored kinds this type covers. */
    public List<String> kinds() {
        return kinds;
    }

    public static LedgerEntryType ofKind(String kind) {
        return Arrays.stream(values()).filter(type -> type.kinds.contains(kind)).findFirst()
                .orElseThrow(() -> new IllegalStateException("Unknown ledger kind " + kind));
    }

    /** What an entry of this type did to the balance: a charge is stored positive and took credit. */
    public long signed(long storedAmount) {
        return this == CHARGE ? -storedAmount : storedAmount;
    }
}
