package com.flowcortex.community.application;

import java.util.List;
import java.util.function.Function;

/** One page of a list; {@code nextCursor} is null on the last one. */
public record CursorPage<T>(List<T> items, String nextCursor) {

    /** Cuts rows read with one past {@code limit} to the page and points the cursor at its last row. */
    static <T> CursorPage<T> of(List<T> rows, int limit, Function<T, ? extends Cursor> position) {
        if (rows.size() <= limit) {
            return new CursorPage<>(List.copyOf(rows), null);
        }
        List<T> items = List.copyOf(rows.subList(0, limit));
        return new CursorPage<>(items, position.apply(items.getLast()).encode());
    }

    public <R> CursorPage<R> map(Function<T, R> mapper) {
        return new CursorPage<>(items.stream().map(mapper).toList(), nextCursor);
    }
}
