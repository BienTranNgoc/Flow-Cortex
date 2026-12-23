package com.flowcortex.community.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** What a member chose for their own profile. No row means private. */
@Repository
public class ProfileSettingsRepository {

    public record ProfileSettings(boolean enabled, boolean openToVisitors, String bio) {

        static final ProfileSettings PRIVATE = new ProfileSettings(false, false, "");
    }

    private final NamedParameterJdbcTemplate jdbc;

    ProfileSettingsRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public ProfileSettings find(UUID userId) {
        return jdbc.query("SELECT enabled, open_to_visitors, bio FROM community_profile WHERE user_id = :user",
                new MapSqlParameterSource("user", userId), (rs, row) -> new ProfileSettings(rs.getBoolean("enabled"),
                        rs.getBoolean("open_to_visitors"), rs.getString("bio")))
                .stream().findFirst().orElse(ProfileSettings.PRIVATE);
    }

    public void save(UUID userId, ProfileSettings settings, Instant now) {
        jdbc.update("INSERT INTO community_profile (user_id, enabled, open_to_visitors, bio, updated_at)"
                + " VALUES (:user, :enabled, :open, :bio, :now) ON CONFLICT (user_id) DO UPDATE SET"
                + " enabled = EXCLUDED.enabled, open_to_visitors = EXCLUDED.open_to_visitors, bio = EXCLUDED.bio,"
                + " updated_at = EXCLUDED.updated_at",
                new MapSqlParameterSource("user", userId).addValue("enabled", settings.enabled())
                        .addValue("open", settings.openToVisitors()).addValue("bio", settings.bio())
                        .addValue("now", Timestamp.from(now)));
    }
}
