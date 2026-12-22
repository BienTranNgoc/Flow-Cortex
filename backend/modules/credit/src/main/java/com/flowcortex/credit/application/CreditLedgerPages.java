package com.flowcortex.credit.application;

import com.flowcortex.credit.domain.LedgerEntryType;
import com.flowcortex.credit.domain.LedgerLine;
import com.flowcortex.credit.infrastructure.CreditLedgerReader;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.user.api.ActivityCursor;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One member's ledger in pages, newest first; the caller decides whose. */
@Service
public class CreditLedgerPages {

    /** All but {@code limit} may be null; {@code from} is inclusive, {@code to} exclusive. */
    public record Query(LedgerEntryType type, Instant from, Instant to, String cursor, int limit) {
    }

    /** {@code nextCursor} is null on the last page. */
    public record Page(List<LedgerLine> lines, String nextCursor) {
    }

    /** A query naming a page or a period that cannot exist; {@code parameter} is the one at fault. */
    public static final class InvalidQueryException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final String parameter;
        private final transient LocalizedMessage reason;

        InvalidQueryException(String parameter, String messageKey) {
            super("Invalid ledger query parameter " + parameter);
            this.parameter = parameter;
            this.reason = new LocalizedMessage(messageKey);
        }

        public String parameter() {
            return parameter;
        }

        public LocalizedMessage reason() {
            return reason;
        }
    }

    private final CreditLedgerReader reader;

    CreditLedgerPages(CreditLedgerReader reader) {
        this.reader = reader;
    }

    /** @throws InvalidQueryException for a malformed cursor or a period that does not start before it ends */
    @Transactional(readOnly = true)
    public Page page(UUID userId, Query query) {
        if (query.from() != null && query.to() != null && !query.from().isBefore(query.to())) {
            throw new InvalidQueryException("from", "credits.ledger.range");
        }
        List<LedgerLine> lines = reader.page(userId, query.type(), query.from(), query.to(), decode(query.cursor()),
                query.limit() + 1);
        if (lines.size() <= query.limit()) {
            return new Page(lines, null);
        }
        List<LedgerLine> shown = lines.subList(0, query.limit());
        LedgerLine last = shown.getLast();
        return new Page(shown,
                new ActivityCursor(last.createdAt(), CreditLedgerReader.CURSOR_SOURCE, last.id()).encode());
    }

    private static ActivityCursor decode(String cursor) {
        if (cursor == null) {
            return null;
        }
        try {
            return ActivityCursor.decode(cursor);
        } catch (IllegalArgumentException malformed) {
            throw new InvalidQueryException("cursor", "credits.ledger.cursor");
        }
    }
}
