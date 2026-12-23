package com.flowcortex.billing.vietqr;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The only part that pretends: it writes the notice a bank would send for the member's own order, from the
 * order alone, and hands it to the intake as a real source would.
 */
@Component
class SimulatedBank {

    private static final long SHORT_BY_VND = 5_000;
    private static final long OVER_BY_VND = 10_000;
    private static final String CONTENT_NAMING_NO_ORDER = "CHUYEN TIEN THU NGHIEM";
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final VietqrOrderRepository orders;
    private final NoticeIntake intake;
    private final Clock clock;

    SimulatedBank(VietqrOrderRepository orders, NoticeIntake intake, Clock clock) {
        this.orders = orders;
        this.intake = intake;
        this.clock = clock;
    }

    /** @throws NoNoticeToResendException when the order has no stored notice to send again */
    NoticeOutcome send(VietqrOrder order, SimulatedNoticeKind kind, String sourceAddress) {
        byte[] notice = switch (kind) {
            case EXACT -> notice(order.transferCode(), order.amountVnd());
            case SHORT -> notice(order.transferCode(), order.amountVnd() - SHORT_BY_VND);
            case OVER -> notice(order.transferCode(), order.amountVnd() + OVER_BY_VND);
            case WRONG_CONTENT -> notice(CONTENT_NAMING_NO_ORDER, order.amountVnd());
            case RESEND_LAST -> orders.newestNoticePayload(order.id()).orElseThrow(NoNoticeToResendException::new);
        };
        return intake.receive(notice, sourceAddress);
    }

    private byte[] notice(String content, long amountVnd) {
        long id = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        ObjectNode body = MAPPER.createObjectNode()
                .put("id", id)
                .put("gateway", "SIMULATED")
                .put("transactionDate",
                        LocalDateTime.ofInstant(clock.instant(), BankNotice.BANK_ZONE).format(BankNotice.TIME))
                .put("accountNumber", TopupOrders.ACCOUNT_NUMBER)
                .putNull("subAccount")
                .putNull("code")
                .put("content", content)
                .put("transferType", "in")
                .put("description", content)
                .put("transferAmount", amountVnd)
                .put("accumulated", 0)
                .put("referenceCode", "SIM" + id);
        return body.toString().getBytes(StandardCharsets.UTF_8);
    }
}
