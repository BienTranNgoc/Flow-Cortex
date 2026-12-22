package com.flowcortex.credit.application;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.domain.CreditAdjustment;
import com.flowcortex.credit.infrastructure.CreditAdjustmentRepository;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.api.StepUpProofs;
import com.flowcortex.user.api.StepUpPurpose;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Credit an admin adds to or removes from a member's wallet. */
@Service
public class CreditAdjustments {

    public static final String BAD_AMOUNT = "CREDIT_ADJUSTMENT_AMOUNT";
    public static final String BELOW_ZERO = "CREDIT_ADJUSTMENT_BELOW_ZERO";
    public static final String KEY_REUSED = "IDEMPOTENCY_KEY_REUSED";

    private static final Logger LOG = LoggerFactory.getLogger(CreditAdjustments.class);

    private final CreditAdjustmentRepository adjustments;
    private final CreditAccounts accounts;
    private final StepUpProofs proofs;
    private final long limit;
    private final Clock clock;

    CreditAdjustments(CreditAdjustmentRepository adjustments, CreditAccounts accounts, StepUpProofs proofs,
            CreditProperties properties, Clock clock) {
        this.adjustments = adjustments;
        this.accounts = accounts;
        this.proofs = proofs;
        this.limit = properties.adjustmentLimit();
        this.clock = clock;
    }

    /** The most credit one adjustment may add or remove. */
    public long limit() {
        return limit;
    }

    /**
     * Writes who, why and how much, moves the wallet and adds the ledger entry in one transaction. A repeated
     * {@code idempotencyKey} of the same actor answers with the first adjustment, moves nothing and needs no new
     * {@code stepUpProof}.
     *
     * @throws UnprocessableEntityException {@link #BAD_AMOUNT} for zero or more than {@link #limit()};
     *         {@link #BELOW_ZERO} when the balance does not hold what is to be removed
     * @throws ConflictException {@link #KEY_REUSED} when the key was used for another adjustment
     * @throws com.flowcortex.user.api.StepUpRequiredException without a fresh proof
     */
    @Transactional
    public CreditAdjustment adjust(UUID actorId, UUID userId, long amount, String reason, UUID idempotencyKey,
            String stepUpProof) {
        if (amount == 0 || amount > limit || amount < -limit) {
            throw refused(BAD_AMOUNT, new LocalizedMessage("credits.adjustment.amount", limit));
        }
        CreditAdjustment wanted = new CreditAdjustment(UUID.randomUUID(), userId, actorId, amount, reason.strip(),
                idempotencyKey, Instant.now(clock).truncatedTo(ChronoUnit.MICROS));
        CreditAdjustment earlier = adjustments.find(actorId, idempotencyKey).orElse(null);
        if (earlier != null) {
            return replay(earlier, wanted);
        }
        proofs.consume(actorId, StepUpPurpose.CREDIT_ADJUSTMENT, stepUpProof);
        if (!adjustments.record(wanted)) {
            return replay(adjustments.find(actorId, idempotencyKey).orElseThrow(), wanted);
        }
        if (!adjustments.apply(wanted)) {
            throw refused(BELOW_ZERO, new LocalizedMessage("credits.adjustment.belowZero", accounts.balance(userId)));
        }
        LOG.info("Credits: outcome=adjustment id={} userId={} actorId={} amount={}", wanted.id(), userId, actorId,
                amount);
        return wanted;
    }

    private static CreditAdjustment replay(CreditAdjustment earlier, CreditAdjustment wanted) {
        if (!earlier.sameRequest(wanted)) {
            throw new ConflictException(new LocalizedMessage("credits.adjustment.keyReused"), KEY_REUSED);
        }
        return earlier;
    }

    private static UnprocessableEntityException refused(String code, LocalizedMessage reason) {
        return new UnprocessableEntityException(reason, code, Map.of("amount", reason));
    }
}
