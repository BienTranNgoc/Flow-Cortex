package com.flowcortex.asset.infrastructure;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Library images read by id across owners, for workflow covers. */
@Repository
public class CoverImageQueries {

    /** A live image and where its file is. */
    public record CoverImage(UUID id, UUID ownerId, String mimeType, String bucket, String objectKey) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public CoverImageQueries(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The images among {@code ids} that are neither in the Trash nor marked missing. */
    public List<CoverImage> live(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.query("SELECT id, owner_id, mime_type, bucket, object_key FROM space_asset WHERE id IN (:ids) "
                + "AND kind = 'image' AND deleted_at IS NULL AND missing_at IS NULL",
                new MapSqlParameterSource("ids", ids),
                (rs, row) -> new CoverImage(rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class),
                        rs.getString("mime_type"), rs.getString("bucket"), rs.getString("object_key")));
    }
}
