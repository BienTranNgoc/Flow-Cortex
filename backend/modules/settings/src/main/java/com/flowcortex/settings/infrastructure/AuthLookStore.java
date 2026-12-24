package com.flowcortex.settings.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The seasonal look periods; a period covers {@code starts_at <= instant < ends_at}. */
@Repository
public class AuthLookStore {

    public record Period(UUID id, String look, Instant startsAt, Instant endsAt, int version, UUID updatedBy,
            Instant updatedAt) {
    }

    private static final String SELECT =
            "SELECT id, look, starts_at, ends_at, version, updated_by, updated_at FROM auth_look_period ";

    private final JdbcTemplate jdbc;

    public AuthLookStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Period> find(UUID id) {
        return jdbc.query(SELECT + "WHERE id = ?", AuthLookStore::period, id).stream().findFirst();
    }

    public Optional<Period> findLive(Instant now) {
        return jdbc.query(SELECT + "WHERE starts_at <= ? AND ends_at > ?", AuthLookStore::period,
                Timestamp.from(now), Timestamp.from(now)).stream().findFirst();
    }

    /** The live period and every coming one, earliest first. */
    public List<Period> open(Instant now) {
        return jdbc.query(SELECT + "WHERE ends_at > ? ORDER BY starts_at", AuthLookStore::period,
                Timestamp.from(now));
    }

    /** The periods that ended last, latest first. */
    public List<Period> ended(Instant now, int limit) {
        return jdbc.query(SELECT + "WHERE ends_at <= ? ORDER BY ends_at DESC LIMIT ?", AuthLookStore::period,
                Timestamp.from(now), limit);
    }

    /** The earliest period overlapping the range, ignoring {@code except} (may be null). */
    public Optional<Period> findOverlapping(Instant start, Instant end, UUID except) {
        return jdbc.query(SELECT + """
                WHERE starts_at < ? AND ends_at > ? AND id IS DISTINCT FROM ?
                ORDER BY starts_at LIMIT 1
                """, AuthLookStore::period, Timestamp.from(end), Timestamp.from(start), except)
                .stream().findFirst();
    }

    public void insert(Period period) {
        jdbc.update("""
                INSERT INTO auth_look_period
                    (id, look, starts_at, ends_at, version, created_by, created_at, updated_by, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, period.id(), period.look(), Timestamp.from(period.startsAt()), Timestamp.from(period.endsAt()),
                period.version(), period.updatedBy(), Timestamp.from(period.updatedAt()), period.updatedBy(),
                Timestamp.from(period.updatedAt()));
    }

    /** Writes the end, version and stamp of an existing period. */
    public void update(Period period) {
        jdbc.update("UPDATE auth_look_period SET ends_at = ?, version = ?, updated_by = ?, updated_at = ? WHERE id = ?",
                Timestamp.from(period.endsAt()), period.version(), period.updatedBy(),
                Timestamp.from(period.updatedAt()), period.id());
    }

    public void delete(UUID id) {
        jdbc.update("DELETE FROM auth_look_period WHERE id = ?", id);
    }

    private static Period period(ResultSet rs, int row) throws SQLException {
        return new Period(rs.getObject("id", UUID.class), rs.getString("look"),
                rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant(),
                rs.getInt("version"), rs.getObject("updated_by", UUID.class),
                rs.getTimestamp("updated_at").toInstant());
    }
}
