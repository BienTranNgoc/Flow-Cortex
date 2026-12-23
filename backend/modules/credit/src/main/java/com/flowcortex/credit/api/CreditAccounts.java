package com.flowcortex.credit.api;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Members' credit balances and what workflow run steps cost. With {@code flowcortex.credits.enabled}
 * off, {@link #debitForStep} allows every step without charging and {@link #refundStep} does nothing;
 * callers that show prices check {@link #enabled()} first.
 *
 * <p>Every pricing method reads {@code rate_card} and {@code capability_pricing} at call time, prices at the
 * current instant whatever the switch says, and throws {@link IllegalStateException} naming the ref or step
 * type when nothing prices it. A {@code free} capability costs {@code 0} and writes no ledger row.
 */
public interface CreditAccounts {

    boolean enabled();

    /**
     * The price of each step type at its unit's default quantity, summed, read in one statement; throws for a
     * type with no mapping, an {@code mc} mapping or no active row.
     */
    long estimate(List<String> stepTypes);

    /**
     * The price of each distinct step type, read in one statement: the same price and the same exceptions as
     * {@link #estimate(List)} gives that type alone. Empty input answers empty without a read.
     */
    Map<String, Long> stepPrices(Collection<String> stepTypes);

    /**
     * What each distinct capability costs, read in one statement: every row of its ref active now with markup
     * applied, the row a run is charged by marked, and the run's price. Reads whatever the switch says, so
     * callers check {@link #enabled()}. Never throws for an unmapped capability (kind {@code none}); empty
     * input answers empty without a read.
     */
    Map<String, PriceTable> priceTables(Collection<String> capabilities);

    /**
     * Prices one rate-card ref at {@code quantity}. The ref must have exactly one key active now (one provider
     * and unit, no model, no dimensions); a ref with several, such as one priced by many providers, throws as
     * ambiguous and is priced through {@link #estimateLines} with the full key of each line.
     */
    long estimate(String rateCardRef, RateQuantity quantity);

    /** Sums the lines, each priced by its full key (ref, unit, provider, model, dimensions) and quantity. */
    long estimateLines(List<RateLine> lines);

    /**
     * Startup check: throws one {@link IllegalStateException} naming every capability that cannot be priced
     * from {@code capability_pricing} and {@code rate_card}, each with its reason.
     */
    void requirePriced(Collection<String> capabilities);

    /** The member's balance; {@code 0} when they have no wallet yet. */
    long balance(UUID userId);

    /**
     * Credits given to the member: the signup grant, admin adjustments and purchases, with what adjustments and
     * reversed purchases took away subtracted.
     */
    long granted(UUID userId);

    /** The credits a payment added to this member's wallet; empty when it added none to it. */
    Optional<Long> toppedUp(UUID userId, UUID paymentId);

    /**
     * Charges the step type's price for one attempt of the step, read in the caller's transaction, only
     * if the balance covers it. Returns {@code false} when it does not (nothing is written); a step that
     * costs nothing is never recorded.
     */
    boolean debitForStep(UUID userId, UUID runId, UUID runStepId, short attempt, String stepType);

    /**
     * Charges one attempt of the step what {@code lines} cost ({@link #estimateLines}), for a step whose price
     * is not its type's fixed price: the same ledger insert, rules and one-charge-per-step-attempt guarantee as
     * {@link #debitForStep(UUID, UUID, UUID, short, String)}; {@code stepType} only labels the log. Empty
     * {@code lines} cost nothing and write nothing; with credits off the lines are not read. A refund through
     * {@link #refundStep} gives back the recorded amount.
     * @throws IllegalStateException naming the line if no active rate prices one of the lines
     */
    boolean debitForStep(UUID userId, UUID runId, UUID runStepId, short attempt, String stepType,
            List<RateLine> lines);

    /**
     * Returns one attempt's charge of the step to its member in the caller's transaction, unless
     * {@code errorCode} is one the member caused. At most once per step attempt, however often it is called.
     */
    void refundStep(UUID runId, UUID runStepId, short attempt, String errorCode);

    /** What the run has cost: its charges minus its refunds. */
    long chargedForRun(UUID runId);

    /**
     * What each run has cost, charges minus refunds, in one grouped read. A run without ledger entries is
     * absent from the map (read it as 0); empty input returns an empty map without a query.
     */
    Map<UUID, Long> chargedForRuns(Collection<UUID> runIds);

    /**
     * What each step of the run has cost over all its attempts, charges minus refunds, in one grouped read. A step
     * without ledger entries is absent from the map (read it as 0); entries that name no step are not listed.
     */
    Map<UUID, Long> chargedForRunSteps(UUID runId);

    /**
     * What the member's runs have cost, per run, counting ledger entries written at or after {@code since}.
     * A run without such entries is absent from the map.
     */
    Map<UUID, Long> chargedForRunsOf(UUID userId, Instant since);
}
