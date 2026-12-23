package com.flowcortex.community.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.shared.web.LocalizedStatusException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CursorPageTest {

    private static final Instant AT = Instant.parse("2026-12-23T01:02:03.456789Z");

    private final UUID one = UUID.randomUUID();
    private final UUID two = UUID.randomUUID();
    private final UUID three = UUID.randomUUID();

    @Test
    void theCursorPointsAtTheLastRowOfAFullPage() {
        CursorPage<UUID> page = CursorPage.of(List.of(one, two, three), 2, id -> new PageCursor(AT, id));

        assertThat(page.items()).containsExactly(one, two);
        assertThat(PageCursor.decode(page.nextCursor())).isEqualTo(new PageCursor(AT, two));
    }

    @Test
    void theLastPageHasNoCursor() {
        CursorPage<UUID> page = CursorPage.of(List.of(one, two), 2, id -> new PageCursor(AT, id));

        assertThat(page.items()).containsExactly(one, two);
        assertThat(page.nextCursor()).isNull();
        assertThat(page.map(UUID::toString).items()).containsExactly(one.toString(), two.toString());
    }

    @Test
    void noCursorReadsFromTheTop() {
        assertThat(PageCursor.decode(null)).isNull();
    }

    /** Not base64, no separator, no number, no id, an overflowing and an out-of-range instant. */
    @ParameterizedTest
    @ValueSource(strings = {"", "%%%", "bm90aGluZw", "eDp5", "MTp5",
        "OTIyMzM3MjAzNjg1NDc3NTgwODo1", "LTE6MDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAw"})
    void anythingElseIsRefused(String value) {
        assertThatThrownBy(() -> PageCursor.decode(value)).isInstanceOf(LocalizedStatusException.class);
    }
}
