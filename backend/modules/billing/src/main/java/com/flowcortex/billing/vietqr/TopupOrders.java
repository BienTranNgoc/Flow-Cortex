package com.flowcortex.billing.vietqr;

import com.flowcortex.billing.catalog.CatalogueReader;
import com.flowcortex.billing.catalog.CatalogueReader.TopupRow;
import com.flowcortex.billing.ledger.OpenPayment;
import com.flowcortex.billing.ledger.PaymentLedger;
import com.flowcortex.billing.ledger.ProviderAnswerApplier;
import com.flowcortex.billing.payment.PaymentOperationRefs;
import com.flowcortex.billing.provider.PaymentProviders;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.QrSvg;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Opening, replacing and reading a member's top-up order. */
@Service
class TopupOrders {

    // A bank number that is no bank's and an account of zeros: a banking app cannot send money to them.
    private static final String BANK_BIN = "999999";
    static final String ACCOUNT_NUMBER = "0000000000";
    private static final String ACCOUNT_NAME = "TAI KHOAN THU NGHIEM";
    private static final String MERCHANT = "SIMULATED";

    private final VietqrOrderRepository orders;
    private final CatalogueReader catalogue;
    private final PaymentLedger ledger;
    private final ProviderAnswerApplier answers;
    private final PaymentProviders providers;
    private final VietqrProperties properties;
    private final Clock clock;
    private final TransactionTemplate transactions;

    TopupOrders(VietqrOrderRepository orders, CatalogueReader catalogue, PaymentLedger ledger,
            ProviderAnswerApplier answers, PaymentProviders providers, VietqrProperties properties, Clock clock,
            PlatformTransactionManager transactionManager) {
        this.orders = orders;
        this.catalogue = catalogue;
        this.ledger = ledger;
        this.answers = answers;
        this.providers = providers;
        this.properties = properties;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** @throws LocalizedStatusException 503 while the simulation is switched off */
    void requireOn() {
        if (providers.find(VietqrSimulatedProvider.KEY).isEmpty()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("feature.turnedOff"));
        }
    }

    /**
     * The member's open order for the package, opening it when there is none. An open order for another package
     * is replaced only when {@code replaceOrderId} names it.
     */
    VietqrOrder open(UUID member, String packageId, String replaceOrderId) {
        TopupRow sold = parse(packageId)
                .flatMap(id -> catalogue.readTopupPackages().stream().filter(p -> p.id().equals(id)).findFirst())
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("billing.topupPackageNotFound"),
                        "topup_package_not_found"));
        try {
            return transactions.execute(status -> openOnce(member, sold, replaceOrderId));
        } catch (DuplicateKeyException openedMeanwhile) {
            // Another request of this member won the one open order: the rule is read again against it.
            return transactions.execute(status -> openOnce(member, sold, replaceOrderId));
        }
    }

    /** The member's own order; an unknown one, another member's and a malformed id are all not found. */
    VietqrOrder find(UUID member, String orderId) {
        return parse(orderId)
                .flatMap(id -> orders.find(member, id))
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("billing.topupOrderNotFound"),
                        "topup_order_not_found"));
    }

    TopupOrderResponse view(VietqrOrder order, String bankName) {
        Instant now = clock.instant();
        TopupOrderResponse.Mismatch mismatch = order.succeededAt() != null ? null
                : orders.newestDecidedNotice(order.id())
                        .filter(n -> "refused".equals(n.outcome()) && "amount_mismatch".equals(n.reason()))
                        .map(n -> new TopupOrderResponse.Mismatch(n.amountVnd(), order.amountVnd()))
                        .orElse(null);
        String qr = QrSvg.dataUrl(
                VietQrPayload.build(BANK_BIN, ACCOUNT_NUMBER, order.amountVnd(), order.transferCode()));
        return new TopupOrderResponse(order.id(), order.packageId(), order.description(), order.amountVnd(),
                order.credits(), order.shownStatus(now), now, order.expiresAt(), order.succeededAt(),
                order.paidLate(), order.transferCode(), bankName, ACCOUNT_NUMBER, ACCOUNT_NAME, qr,
                orders.hasNotice(order.id()), mismatch);
    }

    /** Runs inside one transaction: what it expires stays expired only if the new order is stored with it. */
    private VietqrOrder openOnce(UUID member, TopupRow sold, String replaceOrderId) {
        Instant now = clock.instant();
        String itemRef = VietqrOrder.ITEM_PREFIX + sold.id();
        VietqrOrder open = orders.findPending(member).orElse(null);
        if (open != null && !now.isBefore(open.expiresAt())) {
            expire(open, now);
            open = null;
        }
        if (open != null) {
            if (open.itemRef().equals(itemRef)) {
                return open;
            }
            if (!open.id().toString().equals(replaceOrderId)) {
                throw new OpenOrderExistsException(open);
            }
            expire(open, now);
            orders.closeAt(open.id(), now);
        }
        OpenPayment.OrderTerms terms = new OpenPayment.OrderTerms(sold.credits(), TransferCodes.next(),
                now.plus(properties.orderLifetime()));
        UUID id = ledger.open(new OpenPayment(member, "topup", itemRef, sold.name(), sold.priceVnd(),
                VietqrSimulatedProvider.KEY, MERCHANT, Optional.empty(), Optional.of(terms))).transactionId();
        return orders.find(member, id).orElseThrow();
    }

    private void expire(VietqrOrder order, Instant now) {
        String requestRef = PaymentOperationRefs.newRequestRef();
        answers.apply(VietqrSimulatedProvider.KEY, Optional.of(VietqrSimulatedProvider.event(order.orderRef(),
                requestRef, "expired", null, null, null, now)), "expiry:" + requestRef, now);
    }

    private static Optional<UUID> parse(String value) {
        try {
            return Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
