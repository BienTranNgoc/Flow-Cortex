package com.flowcortex.billing.vietqr;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** An incoming transfer as a bank notice in the shape of SePay's webhook states it. */
record BankNotice(String transactionId, String content, long amountVnd, Instant paidAt) {

    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    static final ZoneId BANK_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** Empty for anything that is not an incoming transfer with an id, a time and an amount. */
    static Optional<BankNotice> parse(byte[] raw) {
        try {
            JsonNode body = MAPPER.readTree(raw);
            String id = body.path("id").asString("");
            JsonNode amount = body.path("transferAmount");
            if (id.isBlank() || id.length() > 64 || !"in".equals(body.path("transferType").asString(""))
                    || !amount.isIntegralNumber() || amount.asLong() <= 0) {
                return Optional.empty();
            }
            Instant paidAt = LocalDateTime.parse(body.path("transactionDate").asString(""), TIME)
                    .atZone(BANK_ZONE).toInstant();
            return Optional.of(new BankNotice(id, body.path("content").asString(""), amount.asLong(), paidAt));
        } catch (JacksonException | DateTimeParseException e) {
            return Optional.empty();
        }
    }

    /** Every piece of the content shaped like a transfer code, overlapping ones too: banks glue text to it. */
    Set<String> candidateCodes() {
        Set<String> codes = new LinkedHashSet<>();
        Matcher matcher = TransferCodes.ANYWHERE.matcher(content.toUpperCase(Locale.ROOT));
        while (matcher.find()) {
            codes.add(matcher.group(1));
        }
        return codes;
    }

    /** The one order the content names; none and several both match nothing. The amount plays no part. */
    <T> Optional<T> match(Function<Collection<String>, List<T>> ordersByCode) {
        Set<String> codes = candidateCodes();
        if (codes.isEmpty()) {
            return Optional.empty();
        }
        List<T> hits = ordersByCode.apply(codes);
        return hits.size() == 1 ? Optional.of(hits.getFirst()) : Optional.empty();
    }
}
