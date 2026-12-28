package com.flowcortex.workflow.infrastructure;

import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.WorkflowRun;
import java.time.Instant;
import java.util.Collection;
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
 * Spring Data JPA repository for {@link WorkflowRun}. {@link #findByIdAndOwnerId} is the
 * enforcement point: runs are always owner-scoped (even for a shared workflow's run) — a
 * lookup outside the caller's id returns empty, which the application layer turns into a 404.
 */
public interface WorkflowRunRepository extends JpaRepository<WorkflowRun, UUID> {

    /** A film's many runs are shown through the film, so no member list, count or result holds one. */
    String NOT_FILM_RUN = "r.workflowId <> :#{T(com.flowcortex.workflow.api.FilmWorkflow).ID}";

    /** The one JPQL predicate that decides which runs are member results; every result query uses it. */
    String MEMBER_RESULT_RUN = "r.status = com.flowcortex.workflow.domain.RunStatus.COMPLETED AND " + NOT_FILM_RUN;

    /** The owner's run; a soft-deleted run is not found, so every owner-scoped caller answers 404 for it. */
    @Query("SELECT r FROM WorkflowRun r WHERE r.id = :id AND r.ownerId = :ownerId AND r.deletedAt IS NULL")
    Optional<WorkflowRun> findByIdAndOwnerId(@Param("id") UUID id, @Param("ownerId") UUID ownerId);

    /**
     * Stamps the owner's finished run as deleted; {@code 0} when it is another owner's, already deleted,
     * missing or still live. The caller holds {@link #lockById} so the status cannot change under the write.
     */
    @Modifying
    @Query(value = "UPDATE workflow_run SET deleted_at = :now WHERE id = :id AND owner_id = :ownerId "
            + "AND deleted_at IS NULL AND status IN ('completed', 'error', 'cancelled')", nativeQuery = true)
    int softDelete(@Param("id") UUID id, @Param("ownerId") UUID ownerId, @Param("now") Instant now);

    /**
     * The owner's live runs, newest start first, with each workflow's name. Every filter that is
     * {@code null} (or {@code favoriteOnly} false) matches all; {@code startedFrom} is inclusive,
     * {@code startedBefore} exclusive.
     */
    @Query(value = "SELECT new com.flowcortex.workflow.infrastructure.RunHistoryRow(r, w.name) "
            + "FROM WorkflowRun r JOIN Workflow w ON w.id = r.workflowId "
            + "WHERE r.ownerId = :ownerId AND r.deletedAt IS NULL AND " + NOT_FILM_RUN + " "
            + "AND (:status IS NULL OR r.status = :status) "
            + "AND (:workflowId IS NULL OR r.workflowId = :workflowId) "
            + "AND (cast(:startedFrom as Instant) IS NULL OR r.startedAt >= :startedFrom) "
            + "AND (cast(:startedBefore as Instant) IS NULL OR r.startedAt < :startedBefore) "
            + "AND (:favoriteOnly = false OR r.favorite = true) "
            + "ORDER BY r.startedAt DESC, r.id DESC",
            countQuery = "SELECT count(r) FROM WorkflowRun r "
                    + "WHERE r.ownerId = :ownerId AND r.deletedAt IS NULL AND " + NOT_FILM_RUN + " "
                    + "AND (:status IS NULL OR r.status = :status) "
                    + "AND (:workflowId IS NULL OR r.workflowId = :workflowId) "
                    + "AND (cast(:startedFrom as Instant) IS NULL OR r.startedAt >= :startedFrom) "
                    + "AND (cast(:startedBefore as Instant) IS NULL OR r.startedAt < :startedBefore) "
                    + "AND (:favoriteOnly = false OR r.favorite = true)")
    Page<RunHistoryRow> findHistory(@Param("ownerId") UUID ownerId, @Param("status") RunStatus status,
            @Param("workflowId") UUID workflowId, @Param("startedFrom") Instant startedFrom,
            @Param("startedBefore") Instant startedBefore, @Param("favoriteOnly") boolean favoriteOnly,
            Pageable page);

    /** Every workflow the owner has a live run of, once each, by name; a deleted workflow is kept. */
    @Query("SELECT DISTINCT new com.flowcortex.workflow.infrastructure.WorkflowChoice(w.id, w.name) "
            + "FROM WorkflowRun r JOIN Workflow w ON w.id = r.workflowId "
            + "WHERE r.ownerId = :ownerId AND r.deletedAt IS NULL AND " + NOT_FILM_RUN + " ORDER BY w.name, w.id")
    List<WorkflowChoice> findHistoryWorkflows(@Param("ownerId") UUID ownerId, Pageable page);

    /** The owner's live runs that have not finished, newest start first (the tray's active bucket). */
    @Query("SELECT new com.flowcortex.workflow.infrastructure.RunHistoryRow(r, w.name) "
            + "FROM WorkflowRun r JOIN Workflow w ON w.id = r.workflowId "
            + "WHERE r.ownerId = :ownerId AND r.deletedAt IS NULL AND r.status IN ("
            + "com.flowcortex.workflow.domain.RunStatus.RUNNING, "
            + "com.flowcortex.workflow.domain.RunStatus.WAITING_APPROVAL, "
            + "com.flowcortex.workflow.domain.RunStatus.CANCELLING) AND " + NOT_FILM_RUN + " "
            + "ORDER BY r.startedAt DESC, r.id DESC")
    List<RunHistoryRow> findTrayActive(@Param("ownerId") UUID ownerId, Pageable page);

    /** The owner's runs that finished at or after {@code finishedSince}, most recently finished first. */
    @Query("SELECT new com.flowcortex.workflow.infrastructure.RunHistoryRow(r, w.name) "
            + "FROM WorkflowRun r JOIN Workflow w ON w.id = r.workflowId "
            + "WHERE r.ownerId = :ownerId AND r.deletedAt IS NULL AND r.status IN ("
            + "com.flowcortex.workflow.domain.RunStatus.COMPLETED, "
            + "com.flowcortex.workflow.domain.RunStatus.ERROR, "
            + "com.flowcortex.workflow.domain.RunStatus.CANCELLED) "
            + "AND r.finishedAt >= :finishedSince AND " + NOT_FILM_RUN + " ORDER BY r.finishedAt DESC, r.id DESC")
    List<RunHistoryRow> findTrayRecent(@Param("ownerId") UUID ownerId, @Param("finishedSince") Instant finishedSince,
            Pageable page);

    /** The owner's runs started at or after {@code since}, deleted ones included: their credits were spent. */
    @Query("SELECT new com.flowcortex.workflow.infrastructure.RunUsageRow(r.id, r.workflowId, w.name, r.status, "
            + "r.startedAt) FROM WorkflowRun r JOIN Workflow w ON w.id = r.workflowId "
            + "WHERE r.ownerId = :ownerId AND r.startedAt >= :since AND " + NOT_FILM_RUN + " "
            + "ORDER BY r.startedAt DESC, r.id DESC")
    List<RunUsageRow> findUsageRows(@Param("ownerId") UUID ownerId, @Param("since") Instant since);

    boolean existsByOwnerIdAndStatus(UUID ownerId, RunStatus status);

    /** Whether the owner has a run in any of {@code statuses}. */
    boolean existsByOwnerIdAndStatusIn(UUID ownerId, Collection<RunStatus> statuses);

    /** A member-result run with its workflow's name; empty for any other run. */
    @Query("SELECT new com.flowcortex.workflow.infrastructure.RunWithWorkflowName(r, w.name) "
            + "FROM WorkflowRun r JOIN Workflow w ON w.id = r.workflowId "
            + "WHERE r.id = :id AND " + MEMBER_RESULT_RUN)
    Optional<RunWithWorkflowName> findCompletedWithWorkflowName(@Param("id") UUID id);

    /** Ids of member-result runs strictly after {@code after} in id order. */
    @Query("SELECT r.id FROM WorkflowRun r WHERE r.id > :after AND " + MEMBER_RESULT_RUN + " ORDER BY r.id")
    List<UUID> findCompletedIdsAfter(@Param("after") UUID after, Pageable page);

    /** Whether the owner has a run of the workflow in {@code status}. */
    boolean existsByWorkflowIdAndOwnerIdAndStatus(UUID workflowId, UUID ownerId, RunStatus status);

    Optional<WorkflowRun> findFirstByOwnerIdAndStatusOrderByStartedAtAscIdAsc(UUID ownerId, RunStatus status);

    Optional<WorkflowRun> findByOwnerIdAndRequestKey(UUID ownerId, String requestKey);

    /** The newest run of {@code workflowId} that a step, or any copy of the step it repeats, started. */
    @Query(value = "SELECT child.id FROM run_step caller "
            + "JOIN run_step copy ON copy.id = COALESCE(caller.origin_step_id, caller.id) "
            + "OR copy.origin_step_id = COALESCE(caller.origin_step_id, caller.id) "
            + "JOIN workflow_run child ON child.parent_step_id = copy.id "
            + "WHERE caller.id = :stepId AND child.workflow_id = :workflowId "
            + "ORDER BY child.started_at DESC, child.id DESC LIMIT 1", nativeQuery = true)
    Optional<UUID> findLatestCalledBy(@Param("stepId") UUID stepId, @Param("workflowId") UUID workflowId);

    /**
     * Running runs with no step in flight: nothing will move them unless someone advances them
     * (a pending next step whose advance was lost, or all steps completed but the run not closed).
     * A running iterate step with no running item in its current attempt is not in flight either:
     * it waits for the advance that follows an item's end. Runs never swept come first, then the
     * one swept longest ago, so a run that never moves cannot keep a newer one out of the batch.
     */
    @Query(value = "SELECT r.id FROM workflow_run r WHERE r.status = 'running' AND NOT EXISTS "
            + "(SELECT 1 FROM run_step s WHERE s.run_id = r.id AND s.status = 'running' "
            + "AND NOT (s.type = 'iterate' AND s.parent_step_id IS NULL AND NOT EXISTS "
            + "(SELECT 1 FROM run_step c WHERE c.parent_step_id = s.id AND c.parent_attempt = s.attempt "
            + "AND c.status = 'running'))) "
            + "ORDER BY r.last_swept_at NULLS FIRST, r.started_at", nativeQuery = true)
    List<UUID> findStalledRunIds(Pageable page);

    /**
     * Running runs with no step in flight, plus Ad Video runs whose clip pair (steps 5–6)
     * was interrupted mid-dispatch so one clip is running while the sibling remains pending.
     */
    @Query(value = "SELECT r.id FROM workflow_run r WHERE r.status = 'running' AND ("
            + "NOT EXISTS (SELECT 1 FROM run_step s WHERE s.run_id = r.id AND s.status = 'running') "
            + "OR (r.workflow_id = '9aa35334-b672-4b6c-93e8-1a4c2cc14301' "
            + "AND EXISTS (SELECT 1 FROM run_step s3 "
            + "JOIN run_step s5 ON s5.run_id = r.id "
            + "JOIN run_step s6 ON s6.run_id = r.id "
            + "WHERE s3.run_id = r.id AND s3.step_order = 3 AND s3.type = 'generate_storyboard' "
            + "AND s5.step_order = 5 AND s5.type = 'generate_video' "
            + "AND (s5.input_ref = '{step:3}' OR s5.input_ref LIKE '{step:3.%') "
            + "AND s6.step_order = 6 AND s6.type = 'generate_video' "
            + "AND (s6.input_ref = '{step:3}' OR s6.input_ref LIKE '{step:3.%') "
            + "AND ((s5.status = 'running' AND s6.status = 'pending') "
            + "OR (s6.status = 'running' AND s5.status = 'pending'))) "
            + "AND (SELECT COUNT(*) FROM run_step pre "
            + "WHERE pre.run_id = r.id AND pre.step_order BETWEEN 1 AND 4 AND pre.status = 'completed') = 4)) "
            + "ORDER BY r.last_swept_at NULLS FIRST, r.started_at", nativeQuery = true)
    List<UUID> findStalledRunIdsWithParallelClips(Pageable page);

    /** Stamps the runs one sweep took; {@code last_swept_at} is not mapped, so saving a run never resets it. */
    @Modifying
    @Transactional
    @Query(value = "UPDATE workflow_run SET last_swept_at = :now WHERE id IN (:ids)", nativeQuery = true)
    int markSwept(@Param("ids") Collection<UUID> ids, @Param("now") Instant now);

    /**
     * Takes the run's row lock for the rest of the caller's transaction. A step transition takes it
     * before touching its step, as a stop does with its first update, so the two never interleave:
     * otherwise each could miss the other's uncommitted change and leave the run {@code cancelling}
     * with nothing left to settle it.
     */
    @Query(value = "SELECT id FROM workflow_run WHERE id = :id FOR UPDATE", nativeQuery = true)
    List<UUID> lockById(@Param("id") UUID id);

    /** {@code running}/{@code waiting_approval} -> {@code cancelling} for the owner's run; {@code 0} otherwise. */
    @Modifying
    @Query("UPDATE WorkflowRun r SET r.status = com.flowcortex.workflow.domain.RunStatus.CANCELLING "
            + "WHERE r.id = :id AND r.ownerId = :ownerId AND r.status IN ("
            + "com.flowcortex.workflow.domain.RunStatus.RUNNING, "
            + "com.flowcortex.workflow.domain.RunStatus.WAITING_APPROVAL)")
    int requestCancel(@Param("id") UUID id, @Param("ownerId") UUID ownerId);

    /** {@code error} -> {@code running} for the owner's run, clearing its failure; {@code 0} otherwise. */
    @Modifying
    @Query("UPDATE WorkflowRun r SET r.status = com.flowcortex.workflow.domain.RunStatus.RUNNING, "
            + "r.errorMessage = NULL, r.finishedAt = NULL "
            + "WHERE r.id = :id AND r.ownerId = :ownerId "
            + "AND r.status = com.flowcortex.workflow.domain.RunStatus.ERROR")
    int reopen(@Param("id") UUID id, @Param("ownerId") UUID ownerId);

    /** {@code cancelling} -> {@code cancelled} once none of the run's steps is running; {@code 0} otherwise. */
    @Modifying
    @Query("UPDATE WorkflowRun r SET r.status = com.flowcortex.workflow.domain.RunStatus.CANCELLED, "
            + "r.finishedAt = :now "
            + "WHERE r.id = :id AND r.status = com.flowcortex.workflow.domain.RunStatus.CANCELLING "
            + "AND NOT EXISTS (SELECT 1 FROM RunStep s WHERE s.runId = r.id "
            + "AND s.status = com.flowcortex.workflow.domain.RunStepStatus.RUNNING)")
    int settleCancelled(@Param("id") UUID id, @Param("now") Instant now);

    /**
     * Every owner's runs, newest first, with their workflow's name. A {@code null} {@code status} or
     * {@code workflowId} matches all. {@code from} (inclusive) and {@code to} (exclusive) are never
     * {@code null}: PostgreSQL cannot type a null timestamp parameter in {@code :x IS NULL}, so an open
     * end is passed as a bound outside any real start time.
     */
    @Query(value = "SELECT new com.flowcortex.workflow.infrastructure.RunWithWorkflowName(r, w.name) "
            + "FROM WorkflowRun r JOIN Workflow w ON w.id = r.workflowId "
            + "WHERE (:status IS NULL OR r.status = :status) "
            + "AND (:workflowId IS NULL OR r.workflowId = :workflowId) "
            + "AND r.startedAt >= :from AND r.startedAt < :to ORDER BY r.startedAt DESC, r.id DESC",
            countQuery = "SELECT count(r) FROM WorkflowRun r WHERE (:status IS NULL OR r.status = :status) "
                    + "AND (:workflowId IS NULL OR r.workflowId = :workflowId) "
                    + "AND r.startedAt >= :from AND r.startedAt < :to")
    Page<RunWithWorkflowName> findAllNewestFirst(@Param("status") RunStatus status,
            @Param("workflowId") UUID workflowId, @Param("from") Instant from, @Param("to") Instant to,
            Pageable page);

    /** A child run still in flight, with the owner its own stop must be issued under. */
    record ChildRef(UUID id, UUID ownerId) {
    }

    /** Runs started by any step of {@code parentRunId} that have not reached a final status. */
    @Query("SELECT new com.flowcortex.workflow.infrastructure.WorkflowRunRepository$ChildRef(r.id, r.ownerId) "
            + "FROM WorkflowRun r WHERE r.parentRunId = :parentRunId AND r.status IN ("
            + "com.flowcortex.workflow.domain.RunStatus.RUNNING, "
            + "com.flowcortex.workflow.domain.RunStatus.WAITING_APPROVAL, "
            + "com.flowcortex.workflow.domain.RunStatus.CANCELLING)")
    List<ChildRef> findRunningChildren(@Param("parentRunId") UUID parentRunId);

    /** Runs started by one step of its parent that have not reached a final status. */
    @Query("SELECT new com.flowcortex.workflow.infrastructure.WorkflowRunRepository$ChildRef(r.id, r.ownerId) "
            + "FROM WorkflowRun r WHERE r.parentStepId = :parentStepId AND r.status IN ("
            + "com.flowcortex.workflow.domain.RunStatus.RUNNING, "
            + "com.flowcortex.workflow.domain.RunStatus.WAITING_APPROVAL, "
            + "com.flowcortex.workflow.domain.RunStatus.CANCELLING)")
    List<ChildRef> findRunningChildrenOfStep(@Param("parentStepId") UUID parentStepId);

    /**
     * Stores the run's insight unless one is already there; {@code 0} then, so a completion heard twice, or two
     * writers racing, never replace the first. Its own transaction: the model call ran outside any.
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE workflow_run SET insight = CAST(:json AS jsonb) WHERE id = :id AND insight IS NULL",
            nativeQuery = true)
    int writeInsightIfAbsent(@Param("id") UUID id, @Param("json") String json);

    /** The step that started this run, or empty for a run no step started. */
    @Query("SELECT r.parentStepId FROM WorkflowRun r WHERE r.id = :runId AND r.parentStepId IS NOT NULL")
    Optional<UUID> findParentStepIdById(@Param("runId") UUID runId);

    /**
     * The run's workflow without loading the run: a caller that updates the run next by query would read its old
     * state again from the persistence context.
     */
    @Query("SELECT r.workflowId FROM WorkflowRun r WHERE r.id = :runId")
    Optional<UUID> findWorkflowIdById(@Param("runId") UUID runId);

    /** {@link #findWorkflowIdById} for the owner's run; empty for a deleted one and for another owner's. */
    @Query("SELECT r.workflowId FROM WorkflowRun r WHERE r.id = :runId AND r.ownerId = :ownerId "
            + "AND r.deletedAt IS NULL")
    Optional<UUID> findWorkflowIdByIdAndOwnerId(@Param("runId") UUID runId, @Param("ownerId") UUID ownerId);
}
