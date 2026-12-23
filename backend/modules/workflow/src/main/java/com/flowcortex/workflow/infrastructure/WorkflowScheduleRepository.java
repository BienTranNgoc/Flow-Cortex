package com.flowcortex.workflow.infrastructure;

import com.flowcortex.workflow.domain.WorkflowSchedule;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Spring Data JPA repository for {@link WorkflowSchedule}. Every write is one statement keyed by the
 * owner and decided in the database: {@link #upsert} on the unique (owner, workflow) pair, {@link #pause}
 * and {@link #resume} on the status they leave. A statement that matches no row answers {@code 0}, which
 * the caller reads as "already there", "not found" or, for resume, "the rule changed" — never a
 * read-then-write.
 */
public interface WorkflowScheduleRepository extends JpaRepository<WorkflowSchedule, UUID> {

    /** A schedule with its workflow's name, read in the same statement. */
    record ScheduleWithWorkflowName(WorkflowSchedule schedule, String workflowName) {
    }

    Optional<WorkflowSchedule> findByOwnerIdAndWorkflowId(UUID ownerId, UUID workflowId);

    /**
     * The owner's schedules whose workflow is not deleted and is visible to the owner (the rule of
     * {@link WorkflowRepository#VISIBLE_TO_OWNER}), optionally of one status; a {@code null} {@code status}
     * matches all. Active ones come first by soonest fire, then paused ones, latest pause first. The order uses a
     * {@code CASE} on the status, not the status text, so it does not depend on alphabetical order.
     */
    @Query(value = "SELECT new com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository"
            + "$ScheduleWithWorkflowName(s, w.name) "
            + "FROM WorkflowSchedule s JOIN Workflow w ON w.id = s.workflowId "
            + "WHERE s.ownerId = :ownerId AND (:status IS NULL OR s.status = :status) AND "
            + WorkflowRepository.VISIBLE_TO_OWNER + " "
            + "ORDER BY CASE WHEN s.status = 'active' THEN 0 ELSE 1 END, s.nextRunAt ASC NULLS LAST, "
            + "s.pausedAt DESC, s.id",
            countQuery = "SELECT count(s) FROM WorkflowSchedule s JOIN Workflow w ON w.id = s.workflowId "
                    + "WHERE s.ownerId = :ownerId AND (:status IS NULL OR s.status = :status) AND "
                    + WorkflowRepository.VISIBLE_TO_OWNER)
    Page<ScheduleWithWorkflowName> findPageVisible(@Param("ownerId") UUID ownerId, @Param("status") String status,
            Pageable page);

    boolean existsByOwnerIdAndStatus(UUID ownerId, String status);

    /**
     * Creates the owner's schedule for the workflow or replaces the existing one, keeping its id and
     * creation time. {@code nextRunAt} is the next fire of an {@code active} schedule and {@code null}
     * for a paused one. A replace that pauses keeps the first pause time of a schedule that was already paused.
     */
    @Transactional
    @Query(value = """
            INSERT INTO workflow_schedule
                (id, owner_id, workflow_id, frequency, day_of_week, day_of_month, local_time, time_zone,
                 status, paused_at, next_run_at, input, form_input, acknowledge_cost, created_at, updated_at)
            VALUES (:id, :ownerId, :workflowId, :frequency, CAST(:dayOfWeek AS smallint),
                    CAST(:dayOfMonth AS smallint), :localTime, :timeZone,
                    CASE WHEN :active THEN 'active' ELSE 'paused' END,
                    CASE WHEN :active THEN NULL ELSE CAST(:now AS timestamptz) END,
                    CAST(:nextRunAt AS timestamptz), CAST(:input AS text), :formInput, :acknowledgeCost,
                    CAST(:now AS timestamptz), CAST(:now AS timestamptz))
            ON CONFLICT (owner_id, workflow_id) DO UPDATE
               SET frequency = EXCLUDED.frequency,
                   day_of_week = EXCLUDED.day_of_week,
                   day_of_month = EXCLUDED.day_of_month,
                   local_time = EXCLUDED.local_time,
                   time_zone = EXCLUDED.time_zone,
                   status = EXCLUDED.status,
                   paused_at = CASE WHEN EXCLUDED.status = 'paused'
                                    THEN COALESCE(workflow_schedule.paused_at, EXCLUDED.paused_at) END,
                   next_run_at = EXCLUDED.next_run_at,
                   pause_reason = NULL,
                   input = EXCLUDED.input,
                   form_input = EXCLUDED.form_input,
                   acknowledge_cost = EXCLUDED.acknowledge_cost,
                   updated_at = EXCLUDED.updated_at
            RETURNING *
            """, nativeQuery = true)
    WorkflowSchedule upsert(@Param("id") UUID id, @Param("ownerId") UUID ownerId,
            @Param("workflowId") UUID workflowId, @Param("frequency") String frequency,
            @Param("dayOfWeek") Short dayOfWeek, @Param("dayOfMonth") Short dayOfMonth,
            @Param("localTime") LocalTime localTime, @Param("timeZone") String timeZone,
            @Param("active") boolean active, @Param("nextRunAt") Instant nextRunAt,
            @Param("input") String input, @Param("formInput") boolean formInput,
            @Param("acknowledgeCost") boolean acknowledgeCost, @Param("now") Instant now);

    /** The same for a plain text input, or none. */
    default WorkflowSchedule upsert(UUID id, UUID ownerId, UUID workflowId, String frequency, Short dayOfWeek,
            Short dayOfMonth, LocalTime localTime, String timeZone, boolean active, Instant nextRunAt, String input,
            boolean acknowledgeCost, Instant now) {
        return upsert(id, ownerId, workflowId, frequency, dayOfWeek, dayOfMonth, localTime, timeZone, active,
                nextRunAt, input, false, acknowledgeCost, now);
    }

    /** {@code active -> paused}; {@code 0} when the owner has no active schedule for the workflow. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE workflow_schedule
               SET status = 'paused', paused_at = :now, next_run_at = NULL, pause_reason = NULL, updated_at = :now
             WHERE owner_id = :ownerId AND workflow_id = :workflowId AND status = 'active'
            """, nativeQuery = true)
    int pause(@Param("ownerId") UUID ownerId, @Param("workflowId") UUID workflowId, @Param("now") Instant now);

    /**
     * {@code paused -> active} with the next fire the caller computed from the given rule. The write also
     * requires the stored rule to still equal that rule, so a concurrent replace that kept the schedule paused
     * cannot end up with the next fire of the rule it replaced. Returns {@code 0} when the owner has no paused
     * schedule for the workflow or its rule changed since the caller read it.
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE workflow_schedule
               SET status = 'active', paused_at = NULL, next_run_at = :nextRunAt, pause_reason = NULL,
                   updated_at = :now
             WHERE owner_id = :ownerId AND workflow_id = :workflowId AND status = 'paused'
               AND frequency = :frequency
               AND day_of_week IS NOT DISTINCT FROM CAST(:dayOfWeek AS smallint)
               AND day_of_month IS NOT DISTINCT FROM CAST(:dayOfMonth AS smallint)
               AND local_time = :localTime AND time_zone = :timeZone
            """, nativeQuery = true)
    int resume(@Param("ownerId") UUID ownerId, @Param("workflowId") UUID workflowId,
            @Param("frequency") String frequency, @Param("dayOfWeek") Short dayOfWeek,
            @Param("dayOfMonth") Short dayOfMonth, @Param("localTime") LocalTime localTime,
            @Param("timeZone") String timeZone, @Param("nextRunAt") Instant nextRunAt, @Param("now") Instant now);

    /**
     * The active schedules whose next fire has passed, longest-waiting first (ties on id), at most {@code limit}.
     * Served by {@code idx_workflow_schedule_due}.
     */
    @Query(value = """
            SELECT * FROM workflow_schedule
             WHERE status = 'active' AND next_run_at <= :now
             ORDER BY next_run_at, id
             LIMIT :limit
            """, nativeQuery = true)
    List<WorkflowSchedule> findDue(@Param("now") Instant now, @Param("limit") int limit);

    /**
     * The tick's claim: moves the cursor of an active schedule from {@code cursor} to {@code next}. The cursor
     * equality is the whole mutual exclusion: another tick, a member's replace, a pause or a delete changes the
     * cursor or the status first, and this answers {@code 0}.
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE workflow_schedule
               SET next_run_at = :next, updated_at = :now
             WHERE id = :id AND status = 'active' AND next_run_at = :cursor
            """, nativeQuery = true)
    int claim(@Param("id") UUID id, @Param("cursor") Instant cursor, @Param("next") Instant next,
            @Param("now") Instant now);

    /** The claim of a schedule whose owner may not have work started: the same statement, and no fire follows. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE workflow_schedule
               SET next_run_at = :next, updated_at = :now
             WHERE id = :id AND status = 'active' AND next_run_at = :cursor
            """, nativeQuery = true)
    int advance(@Param("id") UUID id, @Param("cursor") Instant cursor, @Param("next") Instant next,
            @Param("now") Instant now);

    /**
     * A system pause: {@code active -> paused} with a reason, only while the cursor is still the one the claim
     * wrote ({@code claimedNext}), so a member's replace, pause or delete in between wins and this answers
     * {@code 0}.
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE workflow_schedule
               SET status = 'paused', paused_at = :now, next_run_at = NULL, pause_reason = :reason,
                   updated_at = :now
             WHERE id = :id AND status = 'active' AND next_run_at = :claimedNext
            """, nativeQuery = true)
    int pauseRefused(@Param("id") UUID id, @Param("claimedNext") Instant claimedNext,
            @Param("reason") String reason, @Param("now") Instant now);

    /** How many active schedules are due before {@code cutoff}. */
    @Query(value = "SELECT count(*) FROM workflow_schedule WHERE status = 'active' AND next_run_at < :cutoff",
            nativeQuery = true)
    long countOverdue(@Param("cutoff") Instant cutoff);

    /** Removes the owner's schedule; its fires stay with {@code schedule_id} cleared. Returns the rows removed. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM workflow_schedule WHERE owner_id = :ownerId AND workflow_id = :workflowId",
            nativeQuery = true)
    int deleteByOwnerIdAndWorkflowId(@Param("ownerId") UUID ownerId, @Param("workflowId") UUID workflowId);
}
