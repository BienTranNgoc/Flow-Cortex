package com.flowcortex.workflow.infrastructure;

import com.flowcortex.workflow.domain.ScheduleFire;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Spring Data JPA repository for {@link ScheduleFire}. A fire is inserted {@code starting} and then moves
 * once, to {@code started} or {@code failed}; each move is guarded on {@code status = 'starting'}, so a late
 * or repeated call changes nothing and answers {@code 0}.
 */
public interface ScheduleFireRepository extends JpaRepository<ScheduleFire, UUID> {

    /**
     * Inserts a {@code starting} fire for the owner's schedule in one statement and returns the rows
     * inserted: {@code 0} when the schedule is gone or is not the owner's. The schedule row is locked
     * {@code FOR KEY SHARE}, so a delete committing between the check and the insert makes the select
     * return nothing instead of the insert failing on the foreign key.
     */
    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO workflow_schedule_fire
                (id, owner_id, workflow_id, schedule_id, trigger, scheduled_at, status, request_key, created_at)
            SELECT CAST(:id AS uuid), s.owner_id, s.workflow_id, s.id, CAST(:trigger AS varchar),
                   CAST(:scheduledAt AS timestamptz), 'starting', CAST(:requestKey AS text),
                   CAST(:now AS timestamptz)
              FROM workflow_schedule s
             WHERE s.id = :scheduleId AND s.owner_id = :ownerId
               FOR KEY SHARE OF s
            """, nativeQuery = true)
    int recordForSchedule(@Param("id") UUID id, @Param("scheduleId") UUID scheduleId,
            @Param("ownerId") UUID ownerId, @Param("trigger") String trigger,
            @Param("scheduledAt") Instant scheduledAt, @Param("requestKey") String requestKey,
            @Param("now") Instant now);

    /**
     * Inserts the {@code starting} {@code scheduled} fire of one slot of the schedule: {@code 0} when the schedule
     * is gone. A second fire for the same slot violates {@code uq_workflow_schedule_fire_slot} and throws.
     */
    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO workflow_schedule_fire
                (id, owner_id, workflow_id, schedule_id, trigger, scheduled_at, status, request_key, created_at)
            SELECT CAST(:id AS uuid), s.owner_id, s.workflow_id, s.id, 'scheduled',
                   CAST(:scheduledAt AS timestamptz), 'starting', CAST(:requestKey AS text),
                   CAST(:now AS timestamptz)
              FROM workflow_schedule s
             WHERE s.id = :scheduleId AND s.owner_id = :ownerId
               FOR KEY SHARE OF s
            """, nativeQuery = true)
    int recordScheduled(@Param("id") UUID id, @Param("scheduleId") UUID scheduleId, @Param("ownerId") UUID ownerId,
            @Param("scheduledAt") Instant scheduledAt, @Param("requestKey") String requestKey,
            @Param("now") Instant now);

    /** A scheduled fire that {@link #failStale} failed. */
    record StaleFire(UUID id, UUID ownerId, UUID workflowId) {
    }

    /**
     * Fails the {@code scheduled} fires still {@code starting} since before {@code cutoff} that no run holds the
     * key of, as {@code startInterrupted}, and returns the rows it changed (a second call returns none).
     */
    default List<StaleFire> failStale(Instant cutoff) {
        return failStaleRows(cutoff).stream()
                .map(row -> new StaleFire((UUID) row[0], (UUID) row[1], (UUID) row[2])).toList();
    }

    @Transactional
    @Query(value = """
            UPDATE workflow_schedule_fire f
               SET status = 'failed', error_code = 'startInterrupted',
                   error_key = 'workflow.schedule.startInterrupted', error_args = CAST('[]' AS jsonb)
             WHERE f.trigger = 'scheduled' AND f.status = 'starting' AND f.created_at < :cutoff
               AND NOT EXISTS (SELECT 1 FROM workflow_run r
                                WHERE r.owner_id = f.owner_id AND r.request_key = f.request_key)
            RETURNING f.id, f.owner_id, f.workflow_id
            """, nativeQuery = true)
    List<Object[]> failStaleRows(@Param("cutoff") Instant cutoff);

    /**
     * {@code starting -> started} for the {@code scheduled} fires whose run exists: the run committed and the
     * fire's own update was lost. Returns the rows changed.
     */
    @Transactional
    @Modifying
    @Query(value = """
            UPDATE workflow_schedule_fire f
               SET status = 'started'
             WHERE f.trigger = 'scheduled' AND f.status = 'starting'
               AND EXISTS (SELECT 1 FROM workflow_run r
                            WHERE r.owner_id = f.owner_id AND r.request_key = f.request_key)
            """, nativeQuery = true)
    int healStarted();

    /** {@code starting -> started}; {@code 0} when the fire is not {@code starting}. */
    @Transactional
    @Modifying
    @Query(value = "UPDATE workflow_schedule_fire SET status = 'started' WHERE id = :id AND status = 'starting'",
            nativeQuery = true)
    int markStarted(@Param("id") UUID id);

    /**
     * {@code starting -> failed} with the refusal's code, message key and arguments ({@code argsJson} is a JSON
     * array of strings and numbers, or {@code null}); {@code 0} when the fire is not {@code starting}.
     */
    @Transactional
    @Modifying
    @Query(value = """
            UPDATE workflow_schedule_fire
               SET status = 'failed', error_code = :code, error_key = :key, error_args = CAST(:argsJson AS jsonb)
             WHERE id = :id AND status = 'starting'
            """, nativeQuery = true)
    int markFailed(@Param("id") UUID id, @Param("code") String code, @Param("key") String key,
            @Param("argsJson") String argsJson);

    /**
     * The owner's fires of one workflow, newest first, each with the run holding its request key. The join
     * has no deleted filter: a deleted run is reported through {@code runDeletedAt}, never hidden.
     */
    @Query(value = "SELECT new com.flowcortex.workflow.infrastructure.ScheduleFireRow(f, r.id, r.status, r.deletedAt) "
            + "FROM ScheduleFire f LEFT JOIN WorkflowRun r ON r.ownerId = f.ownerId AND r.requestKey = f.requestKey "
            + "WHERE f.ownerId = :ownerId AND f.workflowId = :workflowId "
            + "ORDER BY f.createdAt DESC, f.id DESC",
            countQuery = "SELECT count(f) FROM ScheduleFire f "
                    + "WHERE f.ownerId = :ownerId AND f.workflowId = :workflowId")
    Page<ScheduleFireRow> findHistory(@Param("ownerId") UUID ownerId, @Param("workflowId") UUID workflowId,
            Pageable page);
}
