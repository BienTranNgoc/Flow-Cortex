package com.flowcortex.workflow.infrastructure;

import com.flowcortex.workflow.domain.DubRuleSuggestion;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface DubRuleSuggestionRepository extends JpaRepository<DubRuleSuggestion, UUID> {

    /** Writes {@code s} unless its run already has suggestions ({@code 0}). */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO dub_rule_suggestion (run_id, failed, pairs, created_at) VALUES (:#{#s.runId}, "
            + ":#{#s.failed}, CAST(:#{#s.pairs} AS jsonb), :#{#s.createdAt}) ON CONFLICT (run_id) DO NOTHING",
            nativeQuery = true)
    int insertIfAbsent(@Param("s") DubRuleSuggestion s);
}
