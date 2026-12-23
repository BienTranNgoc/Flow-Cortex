package com.flowcortex.workflow.infrastructure;

import com.flowcortex.workflow.domain.WorkflowDataEntry;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Spring Data JPA repository for {@link WorkflowDataEntry}. */
public interface WorkflowDataEntryRepository extends JpaRepository<WorkflowDataEntry, UUID> {

    /** The entries a run may read: all for the workflow's owner, only the marked ones for anyone else. */
    String READABLE_BY_RUN = "SELECT e FROM WorkflowDataEntry e, WorkflowRun r, Workflow w "
            + "WHERE r.id = :runId AND e.workflowId = r.workflowId AND w.id = r.workflowId AND e.key = :key "
            + "AND (e.readableByRunners = true OR w.ownerId = r.ownerId)";

    /** An entry without its value, which may be half a megabyte. */
    interface EntrySummary {

        String getKey();

        String getDataType();

        int getSizeBytes();

        boolean getReadableByRunners();

        Instant getCreatedAt();

        Instant getUpdatedAt();
    }

    /** The place of an entry: which workflow, under which key. */
    interface EntryKey {

        UUID getWorkflowId();

        String getKey();
    }

    Optional<WorkflowDataEntry> findByWorkflowIdAndKey(UUID workflowId, String key);

    @Query("SELECT e FROM WorkflowDataEntry e WHERE e.workflowId = :workflowId AND e.readableByRunners = true "
            + "ORDER BY e.updatedAt DESC")
    List<WorkflowDataEntry> findMarked(@Param("workflowId") UUID workflowId);

    @Query("SELECT e.key AS key, e.dataType AS dataType, e.sizeBytes AS sizeBytes, "
            + "e.readableByRunners AS readableByRunners, e.createdAt AS createdAt, e.updatedAt AS updatedAt "
            + "FROM WorkflowDataEntry e WHERE e.workflowId = :workflowId ORDER BY e.updatedAt DESC")
    List<EntrySummary> findSummaries(@Param("workflowId") UUID workflowId);

    @Query("SELECT e.key FROM WorkflowDataEntry e WHERE e.workflowId = :workflowId")
    Set<String> findKeys(@Param("workflowId") UUID workflowId);

    /** Where these workflows hold a marked entry. */
    @Query("SELECT e.workflowId AS workflowId, e.key AS key FROM WorkflowDataEntry e "
            + "WHERE e.workflowId IN :workflowIds AND e.readableByRunners = true")
    List<EntryKey> findMarkedKeys(@Param("workflowIds") Collection<UUID> workflowIds);

    long countByWorkflowId(UUID workflowId);

    /** Removes the entry; returns 0 when there was none. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    int deleteByWorkflowIdAndKey(UUID workflowId, String key);

    /** The entry of the run's own workflow, when the run may read it. */
    @Query(READABLE_BY_RUN)
    Optional<WorkflowDataEntry> findReadableByRun(@Param("runId") UUID runId, @Param("key") String key);

    /** {@link #findReadableByRun} for a {@code template}-typed entry; an entry of any other type is never returned. */
    @Query(READABLE_BY_RUN + " AND e.dataType = 'template'")
    Optional<WorkflowDataEntry> findTemplateForRun(@Param("runId") UUID runId, @Param("key") String key);
}
