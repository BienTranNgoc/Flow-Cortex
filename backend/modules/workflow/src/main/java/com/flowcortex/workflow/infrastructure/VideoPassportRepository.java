package com.flowcortex.workflow.infrastructure;

import com.flowcortex.workflow.domain.VideoPassport;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface VideoPassportRepository extends JpaRepository<VideoPassport, UUID> {

    Optional<VideoPassport> findByRunId(UUID runId);

    /** The passport anyone may ask for by its code; a soft-deleted run's is not found, as for its owner. */
    @Query("SELECT p FROM VideoPassport p JOIN WorkflowRun r ON r.id = p.runId "
            + "WHERE p.code = :code AND r.deletedAt IS NULL")
    Optional<VideoPassport> findByCode(@Param("code") String code);

    /** Writes {@code p} unless its run already has a passport ({@code 0}); the caller then reads whichever row won. */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO video_passport (id, run_id, code, snapshot, sha256, bytes, show_lines, enabled, "
            + "created_at) VALUES (:#{#p.id}, :#{#p.runId}, :#{#p.code}, CAST(:#{#p.snapshot} AS jsonb), "
            + ":#{#p.sha256}, :#{#p.bytes}, :#{#p.showLines}, :#{#p.enabled}, :#{#p.createdAt}) "
            + "ON CONFLICT (run_id) DO NOTHING", nativeQuery = true)
    int insertIfAbsent(@Param("p") VideoPassport p);
}
