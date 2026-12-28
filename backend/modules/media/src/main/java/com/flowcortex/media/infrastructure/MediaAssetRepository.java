package com.flowcortex.media.infrastructure;

import com.flowcortex.media.domain.MediaAsset;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface MediaAssetRepository extends JpaRepository<MediaAsset, UUID> {

    /**
     * Registers an upload as ready unless a row already holds its id or object; 0 then, and no error. Joins the
     * caller's transaction, or runs in its own.
     */
    @Modifying
    @Transactional
    @Query(nativeQuery = true, value = "INSERT INTO media_asset (id, owner_id, space_id, kind, bucket, object_key, "
            + "mime_type, bytes, checksum, status, created_at) VALUES (:id, :ownerId, :spaceId, :kind, :bucket, "
            + ":objectKey, :mimeType, :bytes, :checksum, 'ready', :createdAt) ON CONFLICT DO NOTHING")
    int insertIfAbsent(@Param("id") UUID id, @Param("ownerId") UUID ownerId, @Param("spaceId") UUID spaceId,
            @Param("kind") String kind, @Param("bucket") String bucket, @Param("objectKey") String objectKey,
            @Param("mimeType") String mimeType, @Param("bytes") long bytes, @Param("checksum") String checksum,
            @Param("createdAt") Instant createdAt);

    Optional<MediaAsset> findByIdAndOwnerId(UUID id, UUID ownerId);

    Optional<MediaAsset> findByOwnerIdAndBucketAndObjectKey(UUID ownerId, String bucket, String objectKey);

    List<MediaAsset> findBySourceRunStepIdAndSourceAttempt(UUID sourceRunStepId, Short sourceAttempt);
}
