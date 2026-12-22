package com.flowcortex.billing.checkout;

import com.flowcortex.billing.catalog.CatalogueReader;
import com.flowcortex.billing.catalog.CatalogueReader.TopupRow;
import com.flowcortex.billing.ledger.OpenPayment;
import com.flowcortex.billing.ledger.OpenedPayment;
import com.flowcortex.billing.ledger.PaymentLedger;
import com.flowcortex.billing.payment.PaymentOperationRefs;
import com.flowcortex.billing.provider.InitiatePayment;
import com.flowcortex.billing.provider.PaymentOperationRefusedException;
import com.flowcortex.billing.provider.PaymentProvider;
import com.flowcortex.billing.provider.PaymentProviders;
import com.flowcortex.billing.provider.ProviderCircuitOpenException;
import com.flowcortex.billing.provider.ProviderTransportException;
import com.flowcortex.billing.testgateway.TestGateway;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Opens the order of a top-up package and hands it to the gateway. Price and credit come from the catalogue and
 * are pinned to the order. The only gateway members are sent to is the test gateway; MoMo joins once its
 * merchant contract is signed.
 */
@Service
public class Checkouts {

    public static final String PACKAGE_NOT_FOUND = "topup_package_not_found";
    public static final String ORDER_NOT_FOUND = "checkout_order_not_found";
    public static final String KEY_REUSED = "idempotency_key_reused";

    private static final Logger LOG = LoggerFactory.getLogger(Checkouts.class);
    private static final String TOPUP = "topup";
    private static final Locale VIETNAMESE = Locale.of("vi", "VN");

    private final CheckoutProperties properties;
    private final PaymentProviders providers;
    private final CatalogueReader catalogue;
    private final PaymentLedger ledger;
    private final CheckoutOrderRepository orders;
    private final Clock clock;
    private final TransactionTemplate transactions;

    /**
     * Checkout refuses to start where an order could not be paid or its credit not used, so the switch being on
     * means members can top up.
     */
    Checkouts(CheckoutProperties properties, PaymentProviders providers, CatalogueReader catalogue,
            PaymentLedger ledger, CheckoutOrderRepository orders, Clock clock,
            PlatformTransactionManager transactionManager,
            @Value("${flowcortex.credits.enabled:false}") boolean creditsEnabled) {
        if (properties.enabled() && !creditsEnabled) {
            throw new IllegalStateException(
                    "flowcortex.billing.checkout.enabled sells credits, so it needs flowcortex.credits.enabled");
        }
        if (properties.enabled() && providers.find(TestGateway.KEY).isEmpty()) {
            throw new IllegalStateException("flowcortex.billing.checkout.enabled has no gateway to pay at; it needs"
                    + " flowcortex.billing.test-gateway.enabled, which only a non-production profile may set");
        }
        this.properties = properties;
        this.providers = providers;
        this.catalogue = catalogue;
        this.ledger = ledger;
        this.orders = orders;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /**
     * The member's order for the package. A repeated key answers the order it opened; a new key continues the
     * order still waiting for a payment, unless the catalogue changed its price or credit since: then that order is
     * withdrawn, or continued while an answer to it is still to be applied.
     *
     * @throws LocalizedStatusException 503 while checkout is off or the gateway does not answer
     * @throws NotFoundException {@link #PACKAGE_NOT_FOUND} when the package is not on sale
     * @throws ConflictException {@link #KEY_REUSED} when the key opened an order of another package
     */
    public CheckoutOrder open(UUID member, UUID packageId, UUID idempotencyKey) {
        if (!properties.enabled()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("billing.checkout.turnedOff"));
        }
        CheckoutOrder order = transactions.execute(status -> claim(member, packageId.toString(), idempotencyKey));
        return order.payUrl() == null && order.state() == CheckoutState.WAITING ? sendToGateway(member, order)
                : order;
    }

    /** @throws NotFoundException {@link #ORDER_NOT_FOUND} for an unknown, malformed or another member's reference */
    public CheckoutOrder get(UUID member, String orderRef) {
        return Optional.ofNullable(orderRef).filter(PaymentOperationRefs::isOrderRef)
                .flatMap(ref -> orders.findByOrderRef(member, ref, clock.instant()))
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("billing.checkout.orderNotFound"),
                        ORDER_NOT_FOUND));
    }

    private CheckoutOrder claim(UUID member, String item, UUID key) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        orders.lockMember(member);
        Optional<CheckoutOrder> repeated = orders.findByKey(member, key, now);
        if (repeated.isPresent()) {
            if (!repeated.get().itemRef().equals(item)) {
                throw new ConflictException(new LocalizedMessage("billing.checkout.keyReused"), KEY_REUSED);
            }
            return repeated.get();
        }
        TopupRow offer = catalogue.readTopupPackages().stream().filter(row -> row.id().toString().equals(item))
                .findFirst().orElseThrow(() -> new NotFoundException(
                        new LocalizedMessage("billing.checkout.packageNotFound"), PACKAGE_NOT_FOUND));
        Optional<CheckoutOrder> unclosed = orders.findUnclosed(member, item, now);
        if (unclosed.isPresent()) {
            CheckoutOrder order = unclosed.get();
            if (order.state() == CheckoutState.WAITING && order.amountVnd() == offer.priceVnd()
                    && order.credits() == offer.credits()) {
                return order;
            }
            if (!orders.close(order.transactionId(), now)) {
                return order;
            }
        }
        String description = String.format(VIETNAMESE, "Nạp %,d credit (%s)", offer.credits(), offer.name());
        OpenedPayment opened = ledger.open(new OpenPayment(member, TOPUP, item, description, offer.priceVnd(),
                TestGateway.KEY, TestGateway.MERCHANT_CODE, Optional.empty()));
        orders.insert(opened.transactionId(), member, item, key, offer.credits(), now.plus(properties.orderTtl()),
                now);
        LOG.info("Checkout: outcome=opened transaction={} userId={} item={} amountVnd={} credits={}",
                opened.transactionId(), member, item, offer.priceVnd(), offer.credits());
        return orders.findByOrderRef(member, opened.orderRef(), now).orElseThrow();
    }

    /**
     * Runs outside any transaction. An unanswered call leaves the order open, and the next attempt asks again with
     * the same references; a refusal closes it, so the next attempt opens another.
     */
    private CheckoutOrder sendToGateway(UUID member, CheckoutOrder order) {
        PaymentProvider gateway = providers.find(order.provider())
                .orElseThrow(() -> unavailable(order, "gateway_absent"));
        String payUrl;
        try {
            payUrl = payUrl(gateway.initiatePayment(new InitiatePayment(order.orderRef(), order.requestRef(),
                    order.amountVnd(), order.description(), Optional.empty())).payload());
        } catch (ProviderTransportException | ProviderCircuitOpenException e) {
            throw unavailable(order, "gateway_unreachable");
        } catch (PaymentOperationRefusedException e) {
            payUrl = null;
        }
        if (payUrl == null) {
            transactions.executeWithoutResult(status -> orders.close(order.transactionId(), clock.instant()));
            throw unavailable(order, "gateway_refused");
        }
        orders.recordPayUrl(order.transactionId(), payUrl);
        return get(member, order.orderRef());
    }

    private static String payUrl(JsonNode payload) {
        JsonNode url = payload == null ? null : payload.get("payUrl");
        return url == null || !url.isString() || url.asString().isBlank() ? null : url.asString();
    }

    private static LocalizedStatusException unavailable(CheckoutOrder order, String reason) {
        LOG.warn("Checkout: outcome={} transaction={} provider={}", reason, order.transactionId(), order.provider());
        return new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                new LocalizedMessage("billing.checkout.gatewayUnavailable"));
    }
}
