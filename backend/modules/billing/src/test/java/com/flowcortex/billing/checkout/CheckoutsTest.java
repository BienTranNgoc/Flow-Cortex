package com.flowcortex.billing.checkout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.catalog.CatalogueReader;
import com.flowcortex.billing.catalog.CatalogueReader.TopupRow;
import com.flowcortex.billing.ledger.MoneyStatus;
import com.flowcortex.billing.ledger.OpenPayment;
import com.flowcortex.billing.ledger.OpenedPayment;
import com.flowcortex.billing.ledger.PaymentLedger;
import com.flowcortex.billing.payment.PaymentOperationRefs;
import com.flowcortex.billing.provider.InitiatePayment;
import com.flowcortex.billing.provider.PaymentProvider;
import com.flowcortex.billing.provider.PaymentProviders;
import com.flowcortex.billing.provider.ProviderCallOutcome;
import com.flowcortex.billing.provider.ProviderTransportException;
import com.flowcortex.billing.provider.ProviderTransportException.Kind;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

class CheckoutsTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
    private static final UUID MEMBER = UUID.randomUUID();
    private static final UUID PACKAGE = UUID.randomUUID();
    private static final UUID KEY = UUID.randomUUID();
    private static final UUID TX = UUID.randomUUID();
    private static final String ORDER = PaymentOperationRefs.newOrderRef();
    private static final String REQUEST = UUID.randomUUID().toString();
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final PaymentProvider gateway = mock(PaymentProvider.class);
    private final CatalogueReader catalogue = mock(CatalogueReader.class);
    private final PaymentLedger ledger = mock(PaymentLedger.class);
    private final CheckoutOrderRepository orders = mock(CheckoutOrderRepository.class);
    private Checkouts checkouts;

    @BeforeEach
    void setUp() {
        when(gateway.key()).thenReturn("test");
        when(catalogue.readTopupPackages()).thenReturn(List.of(new TopupRow(PACKAGE, "Tiết kiệm", null, null, null,
                null, null, 150_000, 35_000, null, 1)));
        when(ledger.open(any())).thenReturn(new OpenedPayment(TX, ORDER, REQUEST));
        when(gateway.initiatePayment(any())).thenReturn(new ProviderCallOutcome(null,
                MAPPER.createObjectNode().put("payUrl", "/pay")));
        checkouts = checkouts(true, true, gateway);
    }

    private Checkouts checkouts(boolean enabled, boolean credits, PaymentProvider... providers) {
        return new Checkouts(new CheckoutProperties(enabled, null), new PaymentProviders(List.of(providers)),
                catalogue, ledger, orders, Clock.fixed(NOW, ZoneOffset.UTC), mock(PlatformTransactionManager.class),
                credits);
    }

    private static CheckoutOrder order(UUID item, long amount, CheckoutState state, String payUrl) {
        return new CheckoutOrder(TX, ORDER, REQUEST, item.toString(), "Nạp", amount, 35_000, "test", state, payUrl,
                NOW, NOW.plusSeconds(900), false);
    }

    private void opensNewOrder() {
        when(orders.findByOrderRef(MEMBER, ORDER, NOW))
                .thenReturn(Optional.of(order(PACKAGE, 150_000, CheckoutState.WAITING, null)))
                .thenReturn(Optional.of(order(PACKAGE, 150_000, CheckoutState.WAITING, "/pay")));
    }

    @Test
    void aNewOrderPinsThePriceAndCreditOfTheCatalogueAndGetsItsPayUrl() {
        opensNewOrder();

        CheckoutOrder opened = checkouts.open(MEMBER, PACKAGE, KEY);

        ArgumentCaptor<OpenPayment> payment = ArgumentCaptor.forClass(OpenPayment.class);
        verify(ledger).open(payment.capture());
        assertThat(payment.getValue().amountVnd()).isEqualTo(150_000);
        assertThat(payment.getValue().kind()).isEqualTo("topup");
        assertThat(payment.getValue().description()).isEqualTo("Nạp 35.000 credit (Tiết kiệm)");
        verify(orders).insert(TX, MEMBER, PACKAGE.toString(), KEY, 35_000, NOW.plus(Duration.ofMinutes(15)), NOW);
        verify(gateway).initiatePayment(new InitiatePayment(ORDER, REQUEST, 150_000, "Nạp", Optional.empty()));
        verify(orders).recordPayUrl(TX, "/pay");
        assertThat(opened.payUrl()).isEqualTo("/pay");
    }

    @Test
    void aRepeatedKeyAnswersItsOrderAndAnotherPackageWithThatKeyIsAConflict() {
        CheckoutOrder first = order(PACKAGE, 150_000, CheckoutState.PAID, "/pay");
        when(orders.findByKey(MEMBER, KEY, NOW)).thenReturn(Optional.of(first));

        assertThat(checkouts.open(MEMBER, PACKAGE, KEY)).isEqualTo(first);
        assertThatThrownBy(() -> checkouts.open(MEMBER, UUID.randomUUID(), KEY))
                .isInstanceOf(ConflictException.class)
                .extracting(e -> ((ConflictException) e).getCode()).isEqualTo(Checkouts.KEY_REUSED);
        verifyNoInteractions(ledger);
        verify(gateway, never()).initiatePayment(any());
    }

    @Test
    void aWaitingOrderOfThePackageIsContinued() {
        CheckoutOrder waiting = order(PACKAGE, 150_000, CheckoutState.WAITING, "/pay");
        when(orders.findUnclosed(MEMBER, PACKAGE.toString(), NOW)).thenReturn(Optional.of(waiting));

        assertThat(checkouts.open(MEMBER, PACKAGE, KEY)).isEqualTo(waiting);
        verify(ledger, never()).open(any());
        verify(orders, never()).close(any(), any());
    }

    @Test
    void aFinishedOrRepricedOrderIsClosedAndANewOneOpened() {
        opensNewOrder();
        when(orders.findUnclosed(MEMBER, PACKAGE.toString(), NOW))
                .thenReturn(Optional.of(order(PACKAGE, 140_000, CheckoutState.WAITING, "/pay")));
        when(orders.close(TX, NOW)).thenReturn(true);

        checkouts.open(MEMBER, PACKAGE, KEY);

        verify(orders).close(TX, NOW);
        verify(ledger).open(any());
    }

    @Test
    void aRepricedOrderThatCannotBeClosedYetIsContinued() {
        CheckoutOrder answered = order(PACKAGE, 140_000, CheckoutState.WAITING, "/pay");
        when(orders.findUnclosed(MEMBER, PACKAGE.toString(), NOW)).thenReturn(Optional.of(answered));
        when(orders.close(TX, NOW)).thenReturn(false);

        assertThat(checkouts.open(MEMBER, PACKAGE, KEY)).isEqualTo(answered);
        verify(ledger, never()).open(any());
    }

    @Test
    void aPackageNotOnSaleOpensNothing() {
        assertThatThrownBy(() -> checkouts.open(MEMBER, UUID.randomUUID(), KEY))
                .isInstanceOf(NotFoundException.class)
                .extracting(e -> ((NotFoundException) e).getCode()).isEqualTo(Checkouts.PACKAGE_NOT_FOUND);
        verifyNoInteractions(ledger);
    }

    @Test
    void anUnansweredGatewayKeepsTheOrderAndARefusalClosesIt() {
        when(orders.findByOrderRef(MEMBER, ORDER, NOW))
                .thenReturn(Optional.of(order(PACKAGE, 150_000, CheckoutState.WAITING, null)));
        when(gateway.initiatePayment(any()))
                .thenThrow(new ProviderTransportException(Kind.TIMEOUT, "test", "create", null))
                .thenReturn(new ProviderCallOutcome(null, MAPPER.createObjectNode()));

        assertThatThrownBy(() -> checkouts.open(MEMBER, PACKAGE, KEY)).isInstanceOf(LocalizedStatusException.class)
                .extracting(e -> ((LocalizedStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        verify(orders, never()).close(any(), any());

        assertThatThrownBy(() -> checkouts.open(MEMBER, PACKAGE, KEY)).isInstanceOf(LocalizedStatusException.class);
        verify(orders).close(TX, NOW);
        verify(orders, never()).recordPayUrl(any(), any());
    }

    @Test
    void switchedOffItOpensNothing() {
        assertThatThrownBy(() -> checkouts(false, false).open(MEMBER, PACKAGE, KEY))
                .isInstanceOf(LocalizedStatusException.class);
        verify(orders, never()).insert(any(), any(), any(), any(), anyLong(), any(), any());
        verifyNoInteractions(ledger);
    }

    @Test
    void switchedOnItRefusesToStartWithoutCreditsOrAGateway() {
        assertThatThrownBy(() -> checkouts(true, false, gateway)).hasMessageContaining("flowcortex.credits.enabled");
        assertThatThrownBy(() -> checkouts(true, true))
                .hasMessageContaining("flowcortex.billing.test-gateway.enabled");
    }

    @Test
    void aMalformedReferenceIsNotFoundWithoutARead() {
        assertThatThrownBy(() -> checkouts.get(MEMBER, "fc_x")).isInstanceOf(NotFoundException.class);
        verify(orders, never()).findByOrderRef(any(), eq("fc_x"), any());
    }

    @Test
    void theStateFollowsTheMoneyTheCodeAndTheExpiry() {
        assertThat(state(MoneyStatus.PENDING, null, false)).isEqualTo(CheckoutState.WAITING);
        assertThat(state(MoneyStatus.PENDING, null, true)).isEqualTo(CheckoutState.EXPIRED);
        assertThat(state(MoneyStatus.EXPIRED, "expired", true)).isEqualTo(CheckoutState.EXPIRED);
        assertThat(state(MoneyStatus.SUCCEEDED, "paid", true)).isEqualTo(CheckoutState.PAID);
        assertThat(state(MoneyStatus.PARTIALLY_REFUNDED, null, true)).isEqualTo(CheckoutState.PAID);
        assertThat(state(MoneyStatus.FAILED, "failed", false)).isEqualTo(CheckoutState.FAILED);
        assertThat(state(MoneyStatus.FAILED, "cancelled", false)).isEqualTo(CheckoutState.CANCELLED);
        assertThat(state(MoneyStatus.REFUNDED, null, true)).isEqualTo(CheckoutState.REFUNDED);
        assertThat(state(MoneyStatus.DISPUTED, null, true)).isEqualTo(CheckoutState.REFUNDED);
    }

    private static CheckoutState state(MoneyStatus status, String resultCode, boolean pastExpiry) {
        return CheckoutState.of(status, resultCode, pastExpiry, false, false);
    }

    @Test
    void aWithdrawnOrderCannotBePaidAndAHeldOneSaysSoWhateverItsPayment() {
        assertThat(CheckoutState.of(MoneyStatus.PENDING, null, false, true, false)).isEqualTo(CheckoutState.EXPIRED);
        for (MoneyStatus status : List.of(MoneyStatus.PENDING, MoneyStatus.FAILED, MoneyStatus.EXPIRED,
                MoneyStatus.SUCCEEDED, MoneyStatus.PARTIALLY_REFUNDED)) {
            assertThat(CheckoutState.of(status, null, true, false, true)).isEqualTo(CheckoutState.HELD);
        }
        assertThat(CheckoutState.of(MoneyStatus.REFUNDED, null, false, true, true))
                .isEqualTo(CheckoutState.HELD_REFUNDED);
    }

    @Test
    void theOrderTtlHasBounds() {
        assertThat(new CheckoutProperties(true, null).orderTtl()).isEqualTo(Duration.ofMinutes(15));
        for (Duration wrong : List.of(Duration.ofMinutes(4), Duration.ofHours(25))) {
            assertThatThrownBy(() -> new CheckoutProperties(true, wrong))
                    .hasMessageContaining("flowcortex.billing.checkout.order-ttl");
        }
    }
}
