package com.flowcortex.workflow.infrastructure;

import com.flowcortex.workflow.domain.DubRule;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface DubRuleRepository extends JpaRepository<DubRule, UUID> {

    List<DubRule> findByOwnerIdOrderByCreatedAtDescIdDesc(UUID ownerId);

    List<DubRule> findByOwnerIdAndDeclinedFalseOrderByCreatedAtDescIdDesc(UUID ownerId);

    Optional<DubRule> findByOwnerIdAndZhAndDeclinedFalse(UUID ownerId, String zh);

    Optional<DubRule> findByOwnerIdAndZhAndVi(UUID ownerId, String zh, String vi);

    long countByOwnerIdAndDeclinedFalse(UUID ownerId);

    /**
     * Writes {@code r}; the same pair already stored keeps its row and takes {@code declined} from {@code r}, with a
     * new time when that changes it. Violates the unique index when another wording is remembered for the phrase.
     */
    @Modifying(clearAutomatically = true)
    @Transactional
    @Query(value = "INSERT INTO dub_rule (id, owner_id, zh, vi, declined, created_at) VALUES (:#{#r.id}, "
            + ":#{#r.ownerId}, :#{#r.zh}, :#{#r.vi}, :#{#r.declined}, :#{#r.createdAt}) "
            + "ON CONFLICT (owner_id, zh, vi) DO UPDATE SET declined = EXCLUDED.declined, "
            + "created_at = EXCLUDED.created_at WHERE dub_rule.declined <> EXCLUDED.declined", nativeQuery = true)
    int upsert(@Param("r") DubRule r);

    /** Deletes {@code ownerId}'s rule; {@code 0} when it doesn't exist or is someone else's. */
    @Modifying
    @Transactional
    @Query("DELETE FROM DubRule r WHERE r.id = :id AND r.ownerId = :ownerId")
    int deleteOwned(@Param("id") UUID id, @Param("ownerId") UUID ownerId);
}
