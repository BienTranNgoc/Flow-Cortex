package com.flowcortex.billing.vietqr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.catalog.CatalogueReader;
import com.flowcortex.billing.catalog.CatalogueReader.CycleRow;
import com.flowcortex.billing.catalog.CatalogueReader.PlanRow;
import com.flowcortex.billing.catalog.CatalogueReader.SaleRow;
import com.flowcortex.billing.catalog.CatalogueReader.TopupRow;
import com.flowcortex.billing.catalog.MarketingCopy;
import com.flowcortex.billing.ledger.OpenPayment;
import com.flowcortex.billing.ledger.OpenedPayment;
import com.flowcortex.billing.ledger.PaymentLedger;
import com.flowcortex.billing.ledger.ProviderAnswerApplier;
import com.flowcortex.billing.plan.PlanPeriodRepository;
import com.flowcortex.billing.plan.PlanPeriodRepository.Period;
import com.flowcortex.billing.plan.PlanPeriodRepository.PlanOrderFacts;
import com.flowcortex.billing.plan.RenewalWindow;
import com.flowcortex.billing.provider.PaymentProviders;
import com.flowcortex.billing.vietqr.VietqrOrderRepository.DecidedNotice;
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
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;

class TopupOrdersTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
    private static final Duration LIFETIME = Duration.ofMinutes(15);

    private final VietqrOrderRepository orders = mock(VietqrOrderRepository.class);
    private final CatalogueReader catalogue = mock(CatalogueReader.class);
    private final PlanPeriodRepository periods = mock(PlanPeriodRepository.class);
    private final PaymentLedger ledger = mock(PaymentLedger.class);
    private final ProviderAnswerApplier answers = mock(ProviderAnswerApplier.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final UUID member = UUID.randomUUID();

    private TopupOrders service(PaymentProviders providers) {
        return new TopupOrders(orders, catalogue, periods, ledger, answers, providers,
                new VietqrProperties(true, LIFETIME), clock, txManager);
    }

    private TopupOrders enabledService() {
        return service(new PaymentProviders(List.of(new VietqrSimulatedProvider(orders, clock))));
    }

    private static VietqrOrder topupOrder(UUID id, UUID pkgId, String status, Instant expiresAt, Instant succeededAt) {
        return new VietqrOrder(id, "topup", VietqrOrder.ITEM_PREFIX + pkgId, "Goi nho", 50_000L, 100L,
                status, "ord-" + id, "req-" + id, "FCABCDEFGH23", expiresAt, succeededAt, succeededAt,
                succeededAt == null ? null : "bank-1");
    }

    private static VietqrOrder planOrder(UUID id, String tier, String status, Instant expiresAt, Instant succeededAt) {
        return new VietqrOrder(id, VietqrOrder.PLAN_KIND, tier + VietqrOrder.PLAN_SUFFIX, "Goi Pro (1 thang)",
                449_000L, 500L, status, "ord-" + id, "req-" + id, "FCZYXWVTSR98", expiresAt, succeededAt, succeededAt,
                succeededAt == null ? null : "bank-2");
    }

    private static Period period(String tierId, int position, Instant endsAt) {
        return period(tierId, position, NOW.minus(Duration.ofDays(5)), endsAt, false);
    }

    private static Period period(String tierId, int position, Instant startedAt, Instant endsAt, boolean boughtAhead) {
        return new Period(UUID.randomUUID(), tierId, tierId, tierId, position, UUID.randomUUID(),
                startedAt, endsAt, boughtAhead);
    }

    private static PlanRow planRow(String id, String name, long priceVnd, long credits, SaleRow sale) {
        return new PlanRow(id, name, name, null, null, new MarketingCopy(List.of(), List.of()), false,
                List.of(new CycleRow("monthly", priceVnd, credits, sale)));
    }

    @Test
    void requireOnThrows503WhenSimulatedProviderIsAbsentAndSucceedsWhenPresent() {
        TopupOrders disabled = service(new PaymentProviders(List.of()));

        assertThatThrownBy(disabled::requireOn)
                .isInstanceOfSatisfying(LocalizedStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        enabledService().requireOn();
    }

    @Test
    void openTopupRequiresAnActivePlanAndAKnownPackage() {
        TopupOrders sut = enabledService();
        when(periods.running(member, NOW)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> sut.open(member, UUID.randomUUID().toString(), null))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("topup_requires_active_plan"));

        when(periods.running(member, NOW)).thenReturn(Optional.of(period("pro", 2, NOW.plus(Duration.ofDays(20)))));
        when(catalogue.readTopupPackages()).thenReturn(List.of());

        assertThatThrownBy(() -> sut.open(member, "not-a-uuid", null))
                .isInstanceOfSatisfying(NotFoundException.class,
                        e -> assertThat(e.getCode()).isEqualTo("topup_package_not_found"));
        assertThatThrownBy(() -> sut.open(member, UUID.randomUUID().toString(), null))
                .isInstanceOfSatisfying(NotFoundException.class,
                        e -> assertThat(e.getCode()).isEqualTo("topup_package_not_found"));
    }

    @Test
    void openTopupCreatesOrderReusesSameOpenOrderAndExpiresPastDueOrder() {
        TopupOrders sut = enabledService();
        UUID pkgId = UUID.randomUUID();
        UUID createdId = UUID.randomUUID();
        TopupRow pkg = new TopupRow(pkgId, "Goi nho", "Small", "Mo ta", "Desc", null, null, 50_000L, 100L, "s", 1);
        VietqrOrder created = topupOrder(createdId, pkgId, "pending", NOW.plus(LIFETIME), null);

        when(periods.running(member, NOW)).thenReturn(Optional.of(period("pro", 2, NOW.plus(Duration.ofDays(10)))));
        when(catalogue.readTopupPackages()).thenReturn(List.of(pkg));
        when(orders.findPending(member)).thenReturn(Optional.empty());
        when(ledger.open(any())).thenReturn(new OpenedPayment(createdId, "ord", "req"));
        when(orders.find(member, createdId)).thenReturn(Optional.of(created));

        assertThat(sut.open(member, pkgId.toString(), null)).isEqualTo(created);

        ArgumentCaptor<OpenPayment> opened = ArgumentCaptor.forClass(OpenPayment.class);
        verify(ledger).open(opened.capture());
        assertThat(opened.getValue().kind()).isEqualTo("topup");
        assertThat(opened.getValue().itemRef()).isEqualTo("topup:" + pkgId);
        assertThat(opened.getValue().amountVnd()).isEqualTo(50_000L);
        assertThat(opened.getValue().terms().orElseThrow().credits()).isEqualTo(100L);
        assertThat(opened.getValue().terms().orElseThrow().expiresAt()).isEqualTo(NOW.plus(LIFETIME));

        when(orders.findPending(member)).thenReturn(Optional.of(created));
        assertThat(sut.open(member, pkgId.toString(), null)).isEqualTo(created);
        verify(answers, never()).apply(any(), any(), any(), any());

        VietqrOrder expired = topupOrder(UUID.randomUUID(), UUID.randomUUID(), "pending", NOW, null);
        when(orders.findPending(member)).thenReturn(Optional.of(expired));
        assertThat(sut.open(member, pkgId.toString(), null)).isEqualTo(created);
        verify(answers).apply(eq(VietqrSimulatedProvider.KEY), any(), any(), eq(NOW));
    }

    @Test
    void openTopupRefusesAnotherOpenOrderUnlessReplaceMatchesAndRetriesDuplicateKey() {
        TopupOrders sut = enabledService();
        UUID pkgA = UUID.randomUUID();
        UUID pkgB = UUID.randomUUID();
        UUID openId = UUID.randomUUID();
        UUID replacementId = UUID.randomUUID();
        TopupRow rowB = new TopupRow(pkgB, "Goi lon", "Large", "Mo ta", "Desc", null, null, 150_000L, 400L, "l", 2);
        VietqrOrder openA = topupOrder(openId, pkgA, "pending", NOW.plus(LIFETIME), null);
        VietqrOrder openB = topupOrder(replacementId, pkgB, "pending", NOW.plus(LIFETIME), null);

        when(periods.running(member, NOW)).thenReturn(Optional.of(period("pro", 2, NOW.plus(Duration.ofDays(10)))));
        when(catalogue.readTopupPackages()).thenReturn(List.of(rowB));
        when(orders.findPending(member)).thenReturn(Optional.of(openA));

        assertThatThrownBy(() -> sut.open(member, pkgB.toString(), null))
                .isInstanceOfSatisfying(OpenOrderExistsException.class, e -> assertThat(e.open()).isEqualTo(openA));

        when(ledger.open(any())).thenReturn(new OpenedPayment(replacementId, "ord-b", "req-b"));
        when(orders.find(member, replacementId)).thenReturn(Optional.of(openB));

        assertThat(sut.open(member, pkgB.toString(), openId.toString())).isEqualTo(openB);
        verify(orders).closeAt(openId, NOW);

        when(orders.findPending(member)).thenReturn(Optional.empty(), Optional.of(openB));
        when(ledger.open(any())).thenThrow(new DuplicateKeyException("uq_payment_transaction_vietqr_open"));
        assertThat(sut.open(member, pkgB.toString(), null)).isEqualTo(openB);
    }

    @Test
    void openPlanAppliesSalePriceAndRefusesMissingSameOrLowerPlan() {
        TopupOrders sut = enabledService();
        SaleRow sale = new SaleRow(449_000L, "hs2026", "Sale", "Sale", NOW.minusSeconds(60), NOW.plusSeconds(60));
        PlanRow free = new PlanRow("free", "Free", "Free", null, null, new MarketingCopy(List.of(), List.of()), false,
                List.of(new CycleRow("monthly", 0L, 20L, null)));
        PlanRow starter = planRow("starter", "Starter", 199_000L, 200L, null);
        PlanRow pro = planRow("pro", "Pro", 799_000L, 500L, sale);
        when(catalogue.readPlans()).thenReturn(List.of(free, starter, pro));

        assertThatThrownBy(() -> sut.openPlan(member, "unknown", false, null))
                .isInstanceOfSatisfying(NotFoundException.class, e -> assertThat(e.getCode()).isEqualTo("plan_not_found"));
        assertThatThrownBy(() -> sut.openPlan(member, "free", false, null))
                .isInstanceOfSatisfying(NotFoundException.class, e -> assertThat(e.getCode()).isEqualTo("plan_not_found"));

        Instant endsAt = NOW.plus(Duration.ofDays(25));
        when(periods.unended(member, NOW)).thenReturn(List.of(period("pro", 3, endsAt)));
        when(periods.position("starter")).thenReturn(2);

        assertThatThrownBy(() -> sut.openPlan(member, "pro", false, null))
                .isInstanceOfSatisfying(PlanRefusedException.class, e -> {
                    assertThat(e.reason()).isEqualTo(PlanRefusedException.Reason.ALREADY_ACTIVE);
                    assertThat(e.properties())
                            .containsEntry("planId", "pro")
                            .containsEntry("endsAt", endsAt.toString())
                            .containsEntry("renewalOpensAt", RenewalWindow.opensAt(endsAt).toString());
                });
        assertThatThrownBy(() -> sut.openPlan(member, "starter", false, null))
                .isInstanceOfSatisfying(PlanRefusedException.class, e -> {
                    assertThat(e.reason()).isEqualTo(PlanRefusedException.Reason.CHANGE_NOT_ALLOWED);
                    assertThat(e.properties())
                            .containsEntry("planId", "pro")
                            .containsEntry("endsAt", endsAt.toString());
                });

        Period waiting = period("ultra", 4, endsAt, endsAt.plus(Duration.ofDays(30)), true);
        when(periods.unended(member, NOW)).thenReturn(List.of(period("starter", 2, endsAt), waiting));
        when(periods.position("pro")).thenReturn(3);
        assertThatThrownBy(() -> sut.openPlan(member, "pro", false, null))
                .isInstanceOfSatisfying(PlanRefusedException.class, e -> {
                    assertThat(e.reason()).isEqualTo(PlanRefusedException.Reason.NEXT_PLAN_WAITING);
                    assertThat(e.properties())
                            .containsEntry("planId", "ultra")
                            .containsEntry("startsAt", endsAt.toString());
                });

        when(periods.unended(member, NOW)).thenReturn(List.of(period("starter", 2, endsAt)));
        UUID createdId = UUID.randomUUID();
        VietqrOrder created = planOrder(createdId, "pro", "pending", NOW.plus(LIFETIME), null);
        when(orders.findPending(member)).thenReturn(Optional.empty());
        when(ledger.open(any())).thenReturn(new OpenedPayment(createdId, "ord-p", "req-p"));
        when(orders.find(member, createdId)).thenReturn(Optional.of(created));

        assertThat(sut.openPlan(member, "pro", false, null)).isEqualTo(created);

        ArgumentCaptor<OpenPayment> opened = ArgumentCaptor.forClass(OpenPayment.class);
        verify(ledger).open(opened.capture());
        assertThat(opened.getValue().kind()).isEqualTo(VietqrOrder.PLAN_KIND);
        assertThat(opened.getValue().itemRef()).isEqualTo("pro:monthly");
        assertThat(opened.getValue().amountVnd()).isEqualTo(449_000L);
    }

    @Test
    void openPlanForNextPeriodChecksRunningWaitingAndRenewalWindow() {
        TopupOrders sut = enabledService();
        PlanRow pro = planRow("pro", "Pro", 799_000L, 500L, null);
        when(catalogue.readPlans()).thenReturn(List.of(pro));

        when(periods.unended(member, NOW)).thenReturn(List.of());
        assertThatThrownBy(() -> sut.openPlan(member, "pro", true, null))
                .isInstanceOfSatisfying(PlanRefusedException.class,
                        e -> assertThat(e.reason()).isEqualTo(PlanRefusedException.Reason.NO_RUNNING_PLAN));

        Instant farEnd = NOW.plus(Duration.ofDays(25));
        Period waiting = period("pro", 3, farEnd, farEnd.plus(Duration.ofDays(30)), true);
        when(periods.unended(member, NOW)).thenReturn(List.of(period("pro", 3, farEnd), waiting));
        assertThatThrownBy(() -> sut.openPlan(member, "pro", true, null))
                .isInstanceOfSatisfying(PlanRefusedException.class,
                        e -> assertThat(e.reason()).isEqualTo(PlanRefusedException.Reason.NEXT_PLAN_WAITING));

        when(periods.unended(member, NOW)).thenReturn(List.of(period("pro", 3, farEnd)));
        assertThatThrownBy(() -> sut.openPlan(member, "pro", true, null))
                .isInstanceOfSatisfying(PlanRefusedException.class, e -> {
                    assertThat(e.reason()).isEqualTo(PlanRefusedException.Reason.RENEWAL_NOT_OPEN);
                    assertThat(e.properties())
                            .containsEntry("opensAt", RenewalWindow.opensAt(farEnd).toString())
                            .containsEntry("endsAt", farEnd.toString());
                });

        Instant nearEnd = NOW.plus(Duration.ofDays(2));
        UUID createdId = UUID.randomUUID();
        VietqrOrder created = new VietqrOrder(createdId, VietqrOrder.PLAN_KIND, "pro" + VietqrOrder.NEXT_PLAN_SUFFIX,
                "Gói Pro (1 tháng, kỳ tiếp theo)", 799_000L, 500L, "pending", "ord-n", "req-n",
                "FCZYXWVTSR98", NOW.plus(LIFETIME), null, null, null);
        when(periods.unended(member, NOW)).thenReturn(List.of(period("pro", 3, nearEnd)));
        when(orders.findPending(member)).thenReturn(Optional.empty());
        when(ledger.open(any())).thenReturn(new OpenedPayment(createdId, "ord-n", "req-n"));
        when(orders.find(member, createdId)).thenReturn(Optional.of(created));

        assertThat(sut.openPlan(member, "pro", true, null)).isEqualTo(created);

        ArgumentCaptor<OpenPayment> opened = ArgumentCaptor.forClass(OpenPayment.class);
        verify(ledger).open(opened.capture());
        assertThat(opened.getValue().itemRef()).isEqualTo("pro:monthly-next");
        assertThat(opened.getValue().amountVnd()).isEqualTo(799_000L);
    }

    @Test
    void findAndViewMapMismatchPaidStateAndPlanOutcomes() {
        TopupOrders sut = enabledService();
        UUID orderId = UUID.randomUUID();
        UUID pkgId = UUID.randomUUID();
        VietqrOrder pendingTopup = topupOrder(orderId, pkgId, "pending", NOW.plus(LIFETIME), null);

        when(orders.find(member, orderId)).thenReturn(Optional.of(pendingTopup));
        assertThat(sut.find(member, orderId.toString())).isEqualTo(pendingTopup);
        assertThatThrownBy(() -> sut.find(member, "bad-id")).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> sut.find(member, UUID.randomUUID().toString())).isInstanceOf(NotFoundException.class);

        when(orders.newestDecidedNotice(orderId))
                .thenReturn(Optional.of(new DecidedNotice("refused", "amount_mismatch", 30_000L)));
        when(orders.hasNotice(orderId)).thenReturn(true);

        TopupOrderResponse mismatchView = sut.view(pendingTopup, "Test Bank");
        assertThat(mismatchView.packageId()).isEqualTo(pkgId.toString());
        assertThat(mismatchView.status()).isEqualTo("pending");
        assertThat(mismatchView.hasNotice()).isTrue();
        assertThat(mismatchView.mismatch()).isEqualTo(new TopupOrderResponse.Mismatch(30_000L, 50_000L));
        assertThat(mismatchView.plan()).isNull();
        assertThat(mismatchView.qrDataUrl()).startsWith("data:image/svg+xml;");

        UUID planOrderId = UUID.randomUUID();
        VietqrOrder paidPlan = planOrder(planOrderId, "pro", "succeeded", NOW.plus(LIFETIME), NOW.minusSeconds(10));
        when(orders.hasNotice(planOrderId)).thenReturn(true);
        Instant activeEnd = NOW.plus(Duration.ofDays(30));
        Instant scheduledStart = NOW.plus(Duration.ofDays(5));
        Instant scheduledEnd = NOW.plus(Duration.ofDays(35));
        when(periods.orderPlan(planOrderId, "pro"))
                .thenReturn(new PlanOrderFacts("Pro", "Pro EN", null, activeEnd, false))
                .thenReturn(new PlanOrderFacts("Pro", "Pro EN", scheduledStart, scheduledEnd, false))
                .thenReturn(new PlanOrderFacts("Pro", "Pro EN", null, null, true))
                .thenReturn(new PlanOrderFacts("Pro", "Pro EN", null, null, false));

        TopupOrderResponse activeView = sut.view(paidPlan, "Test Bank");
        assertThat(activeView.mismatch()).isNull();
        assertThat(activeView.packageId()).isNull();
        assertThat(activeView.plan()).isEqualTo(
                new TopupOrderResponse.OrderPlan("pro", "Pro", "Pro EN", "active", activeEnd, null));
        assertThat(sut.view(paidPlan, "Test Bank").plan()).isEqualTo(
                new TopupOrderResponse.OrderPlan("pro", "Pro", "Pro EN", "scheduled", scheduledEnd, scheduledStart));
        assertThat(sut.view(paidPlan, "Test Bank").plan().outcome()).isEqualTo("held");
        assertThat(sut.view(paidPlan, "Test Bank").plan().outcome()).isEqualTo("waiting");
    }
}
