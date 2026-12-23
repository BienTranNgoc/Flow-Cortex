package com.flowcortex.billing.testgateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.payment.PaymentOperationRefs;
import com.flowcortex.billing.payment.PaymentProviderEvent;
import com.flowcortex.billing.provider.CallbackVerification;
import com.flowcortex.billing.provider.CallbackVerification.Rejected;
import com.flowcortex.billing.provider.CallbackVerification.Verified;
import com.flowcortex.billing.provider.InitiatePayment;
import com.flowcortex.billing.provider.QueryTransaction;
import com.flowcortex.billing.testgateway.TestGatewayBook.Entry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TestGatewayTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String ORDER = PaymentOperationRefs.newOrderRef();
    private static final String REQUEST = UUID.randomUUID().toString();

    private final TestGatewayBook book = mock(TestGatewayBook.class);
    private final TestGateway gateway = new TestGateway(book, "key", CLOCK);

    private static String reason(CallbackVerification verification) {
        return ((Rejected) verification).reason();
    }

    private PaymentProviderEvent queried() {
        return gateway.queryTransaction(new QueryTransaction(ORDER, UUID.randomUUID().toString())).event();
    }

    @Test
    void theAnswerItSignsVerifiesAndCarriesTheOrderTheAmountAndTheCode() {
        Verified verified = (Verified) gateway.verifyCallback(
                gateway.signedAnswer(ORDER, REQUEST, 50_000, TestGateway.PAID));

        assertThat(verified.requestId()).isEqualTo(REQUEST);
        assertThat(verified.event().provider()).isEqualTo("test");
        assertThat(verified.event().reference().operationRef()).isEqualTo(ORDER);
        assertThat(verified.event().amount()).isEqualTo(50_000);
        assertThat(verified.event().resultCode()).isEqualTo("paid");
        assertThat(verified.event().providerTimestamp()).isEqualTo(NOW);
        assertThat(verified.payload().get("partnerCode").asString()).isEqualTo(TestGateway.MERCHANT_CODE);
    }

    @Test
    void aChangedMessageAMessageOfAnotherKeyAndGarbageAreRejected() {
        String message = new String(gateway.signedAnswer(ORDER, REQUEST, 50_000, TestGateway.FAILED),
                StandardCharsets.UTF_8);

        assertThat(reason(gateway.verifyCallback(message.replace("\"failed\"", "\"paid\"")
                .getBytes(StandardCharsets.UTF_8)))).isEqualTo("signature_mismatch");
        assertThat(reason(gateway.verifyCallback(new TestGateway(book, "other", CLOCK)
                .signedAnswer(ORDER, REQUEST, 50_000, TestGateway.PAID)))).isEqualTo("signature_mismatch");
        assertThat(reason(gateway.verifyCallback(message.replace("\"signature\"", "\"unsigned\"")
                .getBytes(StandardCharsets.UTF_8)))).isEqualTo("missing_signature");
        assertThat(reason(gateway.verifyCallback("{}".getBytes(StandardCharsets.UTF_8))))
                .isEqualTo("unrecognised_callback");
        assertThat(reason(gateway.verifyCallback("[".getBytes(StandardCharsets.UTF_8))))
                .isEqualTo("unparseable_body");
        assertThat(reason(gateway.verifyCallback(null))).isEqualTo("unparseable_body");
        assertThat(reason(gateway.verifyCallback(gateway.signedAnswer("order-1", REQUEST, 1, TestGateway.PAID))))
                .isEqualTo("reference_not_ours");
    }

    @Test
    void openingSendsThePayerToTheTestPageOfTheOrder() {
        assertThat(gateway.initiatePayment(new InitiatePayment(ORDER, REQUEST, 50_000, "Top-up", Optional.empty()))
                .payload().get("payUrl").asString()).isEqualTo("/billing/test-gateway/" + ORDER);
    }

    @Test
    void aQueryAnswersThePayersAnswerElsePendingUntilTheOrderExpires() {
        when(book.find(ORDER)).thenReturn(Optional.empty());
        assertThat(queried().resultCode()).isEqualTo("pending");

        when(book.find(ORDER)).thenReturn(Optional.of(new Entry(50_000, NOW.plusSeconds(1), null)));
        assertThat(queried().resultCode()).isEqualTo("pending");

        when(book.find(ORDER)).thenReturn(Optional.of(new Entry(50_000, NOW, null)));
        assertThat(queried().resultCode()).isEqualTo("expired");
        assertThat(queried().amount()).isEqualTo(50_000);

        PaymentProviderEvent answer = ((Verified) gateway.verifyCallback(
                gateway.signedAnswer(ORDER, REQUEST, 50_000, TestGateway.CANCELLED))).event();
        when(book.find(ORDER)).thenReturn(Optional.of(new Entry(50_000, NOW, answer)));
        assertThat(queried().resultCode()).isEqualTo("cancelled");
        assertThat(queried().reference().providerTransactionId())
                .isEqualTo(answer.reference().providerTransactionId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "default", "prod", "production", "dev,prod", "staging,production", "live"})
    void productionAndAnyUnnamedProfileRefuseTheGateway(String profiles) {
        assertThatThrownBy(() -> TestGatewayConfig.requireNonProduction(profiles.split(",")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("flowcortex.billing.test-gateway.enabled");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "staging", "dev,observability"})
    void aNonProductionProfileMayUseTheGateway(String profiles) {
        assertThatCode(() -> TestGatewayConfig.requireNonProduction(profiles.split(","))).doesNotThrowAnyException();
    }
}
