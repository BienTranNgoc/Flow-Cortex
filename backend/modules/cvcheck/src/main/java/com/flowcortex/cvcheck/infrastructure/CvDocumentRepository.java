package com.flowcortex.cvcheck.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * CV documents and their versions. Every document query is limited to its owner; the version queries take the id
 * of a document that was read that way.
 */
@Repository
public class CvDocumentRepository {

    private static final String DOCUMENT = "SELECT id, run_id, title, content, suggestions, revision, created_at, "
            + "updated_at FROM cv_document ";

    private final NamedParameterJdbcTemplate jdbc;

    CvDocumentRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record DocumentRow(UUID id, UUID runId, String title, String content, String suggestions, int revision,
            Instant createdAt, Instant updatedAt) {
    }

    public record VersionRow(long id, int revision, String reason, String content, Instant createdAt) {
    }

    /** False when the member already has a document for that run. */
    public boolean insert(UUID id, UUID ownerId, UUID runId, String title, String content, String suggestions,
            Instant now) {
        return jdbc.update("INSERT INTO cv_document (id, owner_id, run_id, title, content, suggestions, revision, "
                + "created_at, updated_at) VALUES (:id, :owner, :run, :title, :content, :suggestions, 1, :now, :now) "
                + "ON CONFLICT (owner_id, run_id) DO NOTHING",
                owned(ownerId).addValue("id", id).addValue("run", runId).addValue("title", title)
                        .addValue("content", content).addValue("suggestions", suggestions)
                        .addValue("now", Timestamp.from(now))) == 1;
    }

    public Optional<DocumentRow> find(UUID ownerId, UUID id) {
        return first(DOCUMENT + "WHERE id = :id AND owner_id = :owner", owned(ownerId).addValue("id", id));
    }

    /** As {@link #find}, holding the row until the transaction ends. */
    public Optional<DocumentRow> lock(UUID ownerId, UUID id) {
        return first(DOCUMENT + "WHERE id = :id AND owner_id = :owner FOR UPDATE", owned(ownerId).addValue("id", id));
    }

    public Optional<DocumentRow> findByRun(UUID ownerId, UUID runId) {
        return first(DOCUMENT + "WHERE owner_id = :owner AND run_id = :run", owned(ownerId).addValue("run", runId));
    }

    /** Newest change first; {@code runId} null lists every document of the member. */
    public List<DocumentRow> list(UUID ownerId, UUID runId) {
        return jdbc.query(DOCUMENT + "WHERE owner_id = :owner AND (CAST(:run AS uuid) IS NULL OR run_id = :run) "
                + "ORDER BY updated_at DESC, id",
                owned(ownerId).addValue("run", runId, Types.OTHER), CvDocumentRepository::document);
    }

    public void update(UUID ownerId, UUID id, String content, int revision, Instant now) {
        jdbc.update("UPDATE cv_document SET content = :content, revision = :revision, updated_at = :now "
                + "WHERE id = :id AND owner_id = :owner",
                owned(ownerId).addValue("id", id).addValue("content", content).addValue("revision", revision)
                        .addValue("now", Timestamp.from(now)));
    }

    public boolean delete(UUID ownerId, UUID id) {
        return jdbc.update("DELETE FROM cv_document WHERE id = :id AND owner_id = :owner",
                owned(ownerId).addValue("id", id)) == 1;
    }

    public int deleteAll(UUID ownerId) {
        return jdbc.update("DELETE FROM cv_document WHERE owner_id = :owner", owned(ownerId));
    }

    public VersionRow addVersion(UUID documentId, int revision, String reason, String content, Instant now) {
        return jdbc.queryForObject("INSERT INTO cv_document_version (document_id, revision, reason, content, "
                + "created_at) VALUES (:document, :revision, :reason, :content, :now) "
                + "RETURNING id, revision, reason, content, created_at",
                ofDocument(documentId).addValue("revision", revision).addValue("reason", reason)
                        .addValue("content", content).addValue("now", Timestamp.from(now)),
                CvDocumentRepository::version);
    }

    /** Newest first. */
    public List<VersionRow> versions(UUID documentId) {
        return jdbc.query("SELECT id, revision, reason, content, created_at FROM cv_document_version "
                + "WHERE document_id = :document ORDER BY id DESC", ofDocument(documentId),
                CvDocumentRepository::version);
    }

    public Optional<VersionRow> newestVersion(UUID documentId) {
        return jdbc.query("SELECT id, revision, reason, content, created_at FROM cv_document_version "
                + "WHERE document_id = :document ORDER BY id DESC LIMIT 1", ofDocument(documentId),
                CvDocumentRepository::version).stream().findFirst();
    }

    public Optional<VersionRow> findVersion(UUID documentId, long versionId) {
        return jdbc.query("SELECT id, revision, reason, content, created_at FROM cv_document_version "
                + "WHERE document_id = :document AND id = :id", ofDocument(documentId).addValue("id", versionId),
                CvDocumentRepository::version).stream().findFirst();
    }

    /** Keeps the version of the opening and the {@code keep} newest of the others. */
    public void prune(UUID documentId, int keep) {
        jdbc.update("DELETE FROM cv_document_version WHERE document_id = :document AND reason <> 'OPENED' "
                + "AND id NOT IN (SELECT id FROM cv_document_version WHERE document_id = :document "
                + "AND reason <> 'OPENED' ORDER BY id DESC LIMIT :keep)",
                ofDocument(documentId).addValue("keep", keep));
    }

    private Optional<DocumentRow> first(String sql, MapSqlParameterSource parameters) {
        return jdbc.query(sql, parameters, CvDocumentRepository::document).stream().findFirst();
    }

    private static MapSqlParameterSource owned(UUID ownerId) {
        return new MapSqlParameterSource("owner", ownerId);
    }

    private static MapSqlParameterSource ofDocument(UUID documentId) {
        return new MapSqlParameterSource("document", documentId);
    }

    private static DocumentRow document(ResultSet rs, int rowNum) throws SQLException {
        return new DocumentRow(rs.getObject("id", UUID.class), rs.getObject("run_id", UUID.class),
                rs.getString("title"), rs.getString("content"), rs.getString("suggestions"), rs.getInt("revision"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }

    private static VersionRow version(ResultSet rs, int rowNum) throws SQLException {
        return new VersionRow(rs.getLong("id"), rs.getInt("revision"), rs.getString("reason"),
                rs.getString("content"), rs.getTimestamp("created_at").toInstant());
    }
}
