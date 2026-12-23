package com.flowcortex.billing.vietqr;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Reading a notice in the shape of SePay's webhook, and finding the one order its content names. */
class BankNoticeTest {

    private static final String CODE = "FCABCDEFGH23";
    private static final String OTHER = "FCZYXWVTSR98";

    @Test
    void aNoticeIsReadWithItsTimeInVietnam() {
        BankNotice notice = notice("""
                {"id": 92704, "gateway": "SIMULATED", "transactionDate": "2026-12-23 10:15:30",
                 "content": "%s", "transferType": "in", "transferAmount": 60000}""".formatted(CODE)).orElseThrow();

        assertThat(notice.transactionId()).isEqualTo("92704");
        assertThat(notice.content()).isEqualTo(CODE);
        assertThat(notice.amountVnd()).isEqualTo(60_000);
        assertThat(notice.paidAt()).isEqualTo(Instant.parse("2026-12-23T03:15:30Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "not json",
        "[]",
        "{}",
        "{\"id\": 1, \"transactionDate\": \"2026-12-23 10:15:30\", \"content\": \"x\", \"transferType\": \"out\","
                + " \"transferAmount\": 1}",
        "{\"id\": 1, \"transactionDate\": \"yesterday\", \"content\": \"x\", \"transferType\": \"in\","
                + " \"transferAmount\": 1}",
        "{\"id\": 1, \"transactionDate\": \"2026-12-23 10:15:30\", \"content\": \"x\", \"transferType\": \"in\","
                + " \"transferAmount\": -5}"})
    void whatIsNotAnIncomingTransferIsNotRead(String raw) {
        assertThat(notice(raw)).isEmpty();
    }

    @Test
    void theCodeIsFoundGluedIntoBankTextInAnyCase() {
        BankNotice notice = withContent("mbvcb.123." + CODE.toLowerCase() + ".CT tu 0123");

        assertThat(notice.candidateCodes()).containsExactly(CODE);
        assertThat(match(notice, CODE)).contains(CODE);
    }

    @Test
    void contentWithoutACodeNamesNoOrder() {
        BankNotice notice = withContent("chuyen tien an trua");

        assertThat(notice.candidateCodes()).isEmpty();
        assertThat(match(notice, CODE)).isEmpty();
    }

    @Test
    void contentNamingTwoOrdersMatchesNeither() {
        BankNotice notice = withContent(CODE + " " + OTHER);

        assertThat(notice.candidateCodes()).containsExactlyInAnyOrder(CODE, OTHER);
        assertThat(match(notice, CODE, OTHER)).isEmpty();
    }

    @Test
    void overlappingCandidatesAreAllLookedUp() {
        // Text glued in front of the code makes a second candidate that starts earlier and overlaps it.
        BankNotice notice = withContent("FCQQ" + CODE);

        assertThat(notice.candidateCodes()).isEqualTo(Set.of("FCQQFCABCDEF", CODE));
        assertThat(match(notice, CODE)).contains(CODE);
    }

    private static java.util.Optional<String> match(BankNotice notice, String... known) {
        return notice.match(codes -> List.of(known).stream().filter(codes::contains).toList());
    }

    private static BankNotice withContent(String content) {
        return new BankNotice("1", content, 60_000, Instant.EPOCH);
    }

    private static java.util.Optional<BankNotice> notice(String raw) {
        return BankNotice.parse(raw.getBytes(StandardCharsets.UTF_8));
    }
}
