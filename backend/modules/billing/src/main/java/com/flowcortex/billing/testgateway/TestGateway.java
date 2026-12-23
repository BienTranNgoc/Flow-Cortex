package com.flowcortex.billing.testgateway;

import com.flowcortex.billing.momo.MomoSigning;
import com.flowcortex.billing.payment.PaymentOperationRefs;
import com.flowcortex.billing.payment.PaymentProviderEvent;
import com.flowcortex.billing.payment.PaymentProviderEvent.Kind;
import com.flowcortex.billing.payment.PaymentProviderEvent.Reference;
import com.flowcortex.billing.provider.CallbackVerification;
import com.flowcortex.billing.provider.InitiatePayment;
import com.flowcortex.billing.provider.PaymentInstrument;
import com.flowcortex.billing.provider.PaymentProvider;
import com.flowcortex.billing.provider.ProviderCallOutcome;
import com.flowcortex.billing.provider.QueryRefund;
import com.flowcortex.billing.provider.QueryTransaction;
import com.flowcortex.billing.provider.Refund;
import com.flowcortex.billing.provider.RefundQueryOutcome;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A gateway that moves no real money. The payer pays on a page of the member app; the answer is a message signed
 * with a key that never leaves this process, so nothing outside can forge one. It cannot refund.
 */
public final class TestGateway implements PaymentProvider {

    public static final String KEY = "test";
    public static final String MERCHANT_CODE = "FLOWCORTEX_TEST";

    /** Result codes; the ledger's table for this provider says what each means for the money. */
    public static final String PAID = "paid";
    public static final String FAILED = "failed";
    public static final String CANCELLED = "cancelled";
    public static final String REFUNDED = "refunded";
    static final String PENDING = "pending";
    static final String EXPIRED = "expired";

    private static final String PAY_PAGE = "/billing/test-gateway/";
    private static final List<String> SIGNED_FIELDS =
            List.of("amount", "orderId", "partnerCode", "requestId", "responseTime", "resultCode", "transId");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final TestGatewayBook book;
    private final String signingKey;
    private final Clock clock;

    TestGateway(TestGatewayBook book, String signingKey, Clock clock) {
        this.book = book;
        this.signingKey = signingKey;
        this.clock = clock;
    }

    /** The signed message that says what became of the order; {@code requestRef} identifies the message. */
    public byte[] signedAnswer(String orderRef, String requestRef, long amountVnd, String resultCode) {
        ObjectNode message = MAPPER.createObjectNode()
                .put("partnerCode", MERCHANT_CODE)
                .put("orderId", orderRef)
                .put("requestId", requestRef)
                .put("amount", amountVnd)
                .put("resultCode", resultCode)
                .put("transId", "T" + UUID.randomUUID().toString().replace("-", ""))
                .put("responseTime", clock.millis());
        return MAPPER.writeValueAsBytes(message.put("signature", signature(message)));
    }

    @Override
    public String key() {
        return KEY;
    }

    @Override
    public Set<PaymentInstrument> offeredInstruments() {
        return Set.of();
    }

    @Override
    public ProviderCallOutcome initiatePayment(InitiatePayment operation) {
        return new ProviderCallOutcome(
                event(Kind.PAYMENT_INITIATION, new Reference(operation.orderRef(), operation.requestRef(), null),
                        PENDING, operation.amountVnd(), clock.instant()),
                MAPPER.createObjectNode().put("payUrl", PAY_PAGE + operation.orderRef()));
    }

    /** The last answer the payer gave; without one, pending until the order's time to pay is over. */
    @Override
    public ProviderCallOutcome queryTransaction(QueryTransaction operation) {
        Instant now = clock.instant();
        TestGatewayBook.Entry entry = book.find(operation.orderRef()).orElse(null);
        Reference unanswered = new Reference(operation.orderRef(), operation.requestRef(), null);
        if (entry == null) {
            return new ProviderCallOutcome(event(Kind.TRANSACTION_QUERY, unanswered, PENDING, null, now), null);
        }
        if (entry.answer() == null) {
            boolean over = entry.expiresAt() != null && !now.isBefore(entry.expiresAt());
            return new ProviderCallOutcome(event(Kind.TRANSACTION_QUERY, unanswered, over ? EXPIRED : PENDING,
                    entry.amountVnd(), now), null);
        }
        PaymentProviderEvent answer = entry.answer();
        return new ProviderCallOutcome(event(Kind.TRANSACTION_QUERY,
                new Reference(operation.orderRef(), operation.requestRef(),
                        answer.reference().providerTransactionId()),
                answer.resultCode(), answer.amount(), answer.providerTimestamp()), null);
    }

    @Override
    public ProviderCallOutcome refund(Refund operation) {
        throw new UnsupportedOperationException("The test gateway does not refund");
    }

    @Override
    public RefundQueryOutcome queryRefund(QueryRefund operation) {
        return new RefundQueryOutcome.Unknown(null);
    }

    @Override
    public CallbackVerification verifyCallback(byte[] rawBody) {
        ObjectNode message = parse(rawBody);
        if (message == null) {
            return rejected("unparseable_body");
        }
        for (String field : SIGNED_FIELDS) {
            JsonNode value = message.get(field);
            boolean number = "amount".equals(field) || "responseTime".equals(field);
            if (value == null || (number ? !value.canConvertToLong() : !value.isString())) {
                return rejected("unrecognised_callback");
            }
        }
        JsonNode presented = message.get("signature");
        if (presented == null || !presented.isString()) {
            return rejected("missing_signature");
        }
        if (!MomoSigning.matches(signature(message), presented.asString())) {
            return rejected("signature_mismatch");
        }
        String orderRef = message.get("orderId").asString();
        String requestRef = message.get("requestId").asString();
        if (!PaymentOperationRefs.isOrderRef(orderRef) || !requestRef.matches(PaymentOperationRefs.UUID_PATTERN)) {
            return rejected("reference_not_ours");
        }
        return new CallbackVerification.Verified(
                event(Kind.INBOUND_PAYMENT_CALLBACK,
                        new Reference(orderRef, requestRef, message.get("transId").asString()),
                        message.get("resultCode").asString(), message.get("amount").asLong(),
                        Instant.ofEpochMilli(message.get("responseTime").asLong())),
                message, requestRef);
    }

    private String signature(ObjectNode message) {
        return MomoSigning.hmacHex(MomoSigning.signingString("test.answer", SIGNED_FIELDS, message), signingKey);
    }

    private PaymentProviderEvent event(Kind kind, Reference reference, String resultCode, Long amount, Instant at) {
        return new PaymentProviderEvent("1", KEY, kind, reference, resultCode, null, amount, at, null,
                clock.instant());
    }

    private static ObjectNode parse(byte[] body) {
        try {
            return body != null && MAPPER.readTree(body) instanceof ObjectNode object ? object : null;
        } catch (JacksonException e) {
            return null;
        }
    }

    private static CallbackVerification rejected(String reason) {
        return new CallbackVerification.Rejected(reason, null);
    }
}
