package com.flowcortex.llm.vendor;

import java.util.function.Function;

/** What a vendor call came to: a value, or the {@link VendorFailure} that stopped it. */
public sealed interface VendorResult<T> permits VendorResult.Ok, VendorResult.Failed {

    record Ok<T>(T value) implements VendorResult<T> {
    }

    record Failed<T>(VendorFailure failure) implements VendorResult<T> {
    }

    static <T> VendorResult<T> failed(VendorFailure failure) {
        return new Failed<>(failure);
    }

    static <T> VendorResult<T> failed(VendorFailure.Reason reason, String detail) {
        return new Failed<>(VendorFailure.of(reason, detail));
    }

    default <R> VendorResult<R> flatMap(Function<? super T, VendorResult<R>> next) {
        return switch (this) {
            case Ok<T> ok -> next.apply(ok.value());
            case Failed<T> failed -> new Failed<>(failed.failure());
        };
    }
}
