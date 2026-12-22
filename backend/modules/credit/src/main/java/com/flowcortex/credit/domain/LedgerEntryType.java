package com.flowcortex.credit.domain;

import java.util.Arrays;

/** What a ledger entry is to the member who reads it; each type is stored as one ledger kind. */
public enum LedgerEntryType {
    GIFT(CreditLedgerEntry.GRANT),
    CHARGE(CreditLedgerEntry.DEBIT),
    REFUND(CreditLedgerEntry.REFUND),
    ADJUSTMENT(CreditLedgerEntry.ADJUSTMENT),
    PURCHASE(CreditLedgerEntry.PURCHASE),
    REVERSAL(CreditLedgerEntry.REVERSAL);

    private final String kind;

    LedgerEntryType(String kind) {
        this.kind = kind;
    }

    public String kind() {
        return kind;
    }

    public static LedgerEntryType ofKind(String kind) {
        return Arrays.stream(values()).filter(type -> type.kind.equals(kind)).findFirst()
                .orElseThrow(() -> new IllegalStateException("Unknown ledger kind " + kind));
    }

    /** What an entry of this type did to the balance: a charge is stored positive and took credit. */
    public long signed(long storedAmount) {
        return this == CHARGE ? -storedAmount : storedAmount;
    }
}
