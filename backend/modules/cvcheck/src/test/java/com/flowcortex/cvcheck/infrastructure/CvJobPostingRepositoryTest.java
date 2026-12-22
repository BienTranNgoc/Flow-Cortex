package com.flowcortex.cvcheck.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class CvJobPostingRepositoryTest {

    @Test
    void upsertForRoleRegistersVarcharSqlTypeForNullAndNonNullEmbedding() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.batchUpdate(anyString(), any(SqlParameterSource[].class))).thenReturn(new int[]{1, 1});
        CvJobPostingRepository repository = new CvJobPostingRepository(jdbc);

        Instant now = Instant.now();
        JobPosting withoutEmbedding = new JobPosting("TopCV", "id-1", "Java Dev", "VNG", "HCMC",
                "", "", List.of("Java"), "Backend", "https://ex/1", now);
        JobPosting withEmbedding = new JobPosting("ITviec", "id-2", "Spring Dev", "FPT", "Hanoi",
                "", "", List.of("Spring"), "API", "https://ex/2", now, new float[]{0.5f, 0.25f});

        int updated = repository.upsertForRole("java dev", List.of(withoutEmbedding, withEmbedding), now);

        assertThat(updated).isEqualTo(2);
        ArgumentCaptor<SqlParameterSource[]> captor = ArgumentCaptor.forClass(SqlParameterSource[].class);
        verify(jdbc).batchUpdate(anyString(), captor.capture());

        SqlParameterSource[] batch = captor.getValue();
        assertThat(batch).hasSize(2);
        assertThat(batch[0].getSqlType("embedding")).isEqualTo(Types.VARCHAR);
        assertThat(batch[0].getValue("embedding")).isNull();
        assertThat(batch[1].getSqlType("embedding")).isEqualTo(Types.VARCHAR);
        assertThat(batch[1].getValue("embedding")).isEqualTo("{0.5,0.25}");
    }

    @Test
    void upsertForRoleWritesTheModelTagWithTheVectorAndKeepsBothWhenTheNewVectorIsNull() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.batchUpdate(anyString(), any(SqlParameterSource[].class))).thenReturn(new int[]{1, 1});
        CvJobPostingRepository repository = new CvJobPostingRepository(jdbc);
        Instant now = Instant.now();
        JobPosting plain = new JobPosting("TopCV", "id-1", "Java Dev", "VNG", "HCMC",
                "", "", List.of("Java"), "Backend", "https://ex/1", now);
        JobPosting tagged = plain.withEmbedding(new float[]{0.5f}, "ollama/bge-m3");

        repository.upsertForRole("java dev", List.of(plain, tagged), now);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<SqlParameterSource[]> captor = ArgumentCaptor.forClass(SqlParameterSource[].class);
        verify(jdbc).batchUpdate(sql.capture(), captor.capture());
        assertThat(captor.getValue()[0].getSqlType("embeddingModel")).isEqualTo(Types.VARCHAR);
        assertThat(captor.getValue()[0].getValue("embeddingModel")).isNull();
        assertThat(captor.getValue()[1].getSqlType("embeddingModel")).isEqualTo(Types.VARCHAR);
        assertThat(captor.getValue()[1].getValue("embeddingModel")).isEqualTo("ollama/bge-m3");
        assertThat(sql.getValue().replaceAll("\\s+", " "))
                .contains("embedding = COALESCE(EXCLUDED.embedding, cv_job_postings.embedding)")
                .contains("embedding_model = CASE WHEN EXCLUDED.embedding IS NULL"
                        + " THEN cv_job_postings.embedding_model ELSE EXCLUDED.embedding_model END");
    }

    @Test
    void clearingThePostingsVectorClearsItsTagToo() {
        JobPosting noModel = new JobPosting("TopCV", "id-1", "Java Dev", "VNG", "HCMC",
                "", "", List.of(), "", "https://ex/1", null, new float[]{1f}, "ollama/bge-m3")
                .withEmbedding(null, "ollama/bge-m3");

        assertThat(noModel.embedding()).isNull();
        assertThat(noModel.embeddingModel()).isNull();
    }

    @Test
    void findStaleAsksForNullOrOtherModelRowsOldestFirstAndMapsIdAndTag() throws SQLException {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        CvJobPostingRepository repository = new CvJobPostingRepository(jdbc);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<RowMapper<CvJobPostingRepository.StalePosting>> mapper = ArgumentCaptor.forClass(RowMapper.class);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
        when(jdbc.query(sql.capture(), params.capture(), mapper.capture())).thenReturn(List.of());

        assertThat(repository.findStale("ollama/bge-m3", 7)).isEmpty();

        assertThat(sql.getValue()).contains("embedding IS NULL OR embedding_model IS DISTINCT FROM :model")
                .contains("ORDER BY synced_at ASC").contains("LIMIT :limit");
        assertThat(params.getValue().getValue("model")).isEqualTo("ollama/bge-m3");
        assertThat(params.getValue().getValue("limit")).isEqualTo(7);
        java.util.UUID id = java.util.UUID.randomUUID();
        Array vector = mock(Array.class);
        when(vector.getArray()).thenReturn(new Float[]{1.0f});
        ResultSet rs = mockResultSet("Java", null, vector);
        when(rs.getObject("id", java.util.UUID.class)).thenReturn(id);
        CvJobPostingRepository.StalePosting row = mapper.getValue().mapRow(rs, 0);
        assertThat(row.id()).isEqualTo(id);
        assertThat(row.posting().embeddingModel()).isEqualTo("gemini-embedding-001");
    }

    @Test
    void updateEmbeddingWritesTheVectorAndItsModelTogetherForOneRow() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        CvJobPostingRepository repository = new CvJobPostingRepository(jdbc);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
        when(jdbc.update(sql.capture(), params.capture())).thenReturn(1);
        java.util.UUID id = java.util.UUID.randomUUID();

        assertThat(repository.updateEmbedding(id, new float[]{0.5f, 0.25f}, "ollama/bge-m3")).isEqualTo(1);

        assertThat(sql.getValue()).contains("UPDATE cv_job_postings")
                .contains("embedding = CAST(:embedding AS real[])").contains("embedding_model = :model")
                .contains("WHERE id = :id");
        assertThat(params.getValue().getValue("embedding")).isEqualTo("{0.5,0.25}");
        assertThat(params.getValue().getSqlType("embedding")).isEqualTo(Types.VARCHAR);
        assertThat(params.getValue().getValue("model")).isEqualTo("ollama/bge-m3");
        assertThat(params.getValue().getValue("id")).isEqualTo(id);
    }

    @Test
    void updateEmbeddingWithAnEmptyVectorWritesNothing() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        CvJobPostingRepository repository = new CvJobPostingRepository(jdbc);

        assertThat(repository.updateEmbedding(java.util.UUID.randomUUID(), new float[0], "m")).isZero();
        assertThat(repository.updateEmbedding(java.util.UUID.randomUUID(), null, "m")).isZero();

        verify(jdbc, never()).update(anyString(), any(SqlParameterSource.class));
    }

    @Test
    void upsertForRoleHandlesEmptyListNullPublishedAtAndNonFiniteEmbeddings() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.batchUpdate(anyString(), any(SqlParameterSource[].class))).thenReturn(new int[]{1, 1});
        CvJobPostingRepository repository = new CvJobPostingRepository(jdbc);

        assertThat(repository.upsertForRole("java", List.of(), Instant.now())).isZero();
        verify(jdbc, never()).batchUpdate(anyString(), any(SqlParameterSource[].class));

        JobPosting emptyVec = new JobPosting("TopCV", "id-1", "Java Dev", "VNG", "HCMC",
                "", "", List.of("Java"), "Backend", "https://ex/1", null, new float[0]);
        JobPosting nonFiniteVec = new JobPosting("TopCV", "id-2", "Java Dev", "VNG", "HCMC",
                "", "", List.of("Java", "Spring"), "Backend", "https://ex/2", null,
                new float[]{Float.NaN, Float.POSITIVE_INFINITY, 0.75f});

        repository.upsertForRole("java", List.of(emptyVec, nonFiniteVec), Instant.now());

        ArgumentCaptor<SqlParameterSource[]> captor = ArgumentCaptor.forClass(SqlParameterSource[].class);
        verify(jdbc).batchUpdate(anyString(), captor.capture());
        assertThat(captor.getValue()[0].getValue("publishedAt")).isNull();
        assertThat(captor.getValue()[0].getValue("embedding")).isNull();
        assertThat(captor.getValue()[1].getValue("embedding")).isEqualTo("{0.0,0.0,0.75}");
    }

    @Test
    void deleteStaleAndQueryMethodsMapRowsAndEmbeddings() throws SQLException {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        CvJobPostingRepository repository = new CvJobPostingRepository(jdbc);
        Instant now = Instant.now();

        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(3);
        assertThat(repository.deleteStale(now)).isEqualTo(3);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<RowMapper<JobPosting>> mapperCaptor = ArgumentCaptor.forClass(RowMapper.class);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), mapperCaptor.capture())).thenReturn(List.of());

        assertThat(repository.findFreshByRoleKey("java", now, 10)).isEmpty();
        assertThat(repository.findAllFresh(now, 20)).isEmpty();

        RowMapper<JobPosting> mapper = mapperCaptor.getAllValues().getFirst();
        ResultSet rsNulls = mockResultSet(null, null, null);
        JobPosting mappedNulls = mapper.mapRow(rsNulls, 0);
        assertThat(mappedNulls.tags()).isEmpty();
        assertThat(mappedNulls.publishedAt()).isNull();
        assertThat(mappedNulls.embedding()).isNull();

        Array floatArray = mock(Array.class);
        when(floatArray.getArray()).thenReturn(new Float[]{1.0f, null, 2.5f});
        ResultSet rsFloats = mockResultSet("  ", Timestamp.from(now), floatArray);
        JobPosting mappedFloats = mapper.mapRow(rsFloats, 1);
        assertThat(mappedFloats.tags()).isEmpty();
        assertThat(mappedFloats.publishedAt()).isEqualTo(now);
        assertThat(mappedFloats.embedding()).containsExactly(1.0f, 0.0f, 2.5f);
        assertThat(mappedFloats.embeddingModel()).isEqualTo("gemini-embedding-001");
        assertThat(mappedNulls.embeddingModel()).isNull();
        verify(floatArray).free();

        Array numArray = mock(Array.class);
        when(numArray.getArray()).thenReturn(new Number[]{1.5d, null});
        ResultSet rsNums = mockResultSet("Java, , Spring ", Timestamp.from(now), numArray);
        JobPosting mappedNums = mapper.mapRow(rsNums, 2);
        assertThat(mappedNums.tags()).containsExactly("Java", "Spring");
        assertThat(mappedNums.embedding()).containsExactly(1.5f, 0.0f);
        verify(numArray).free();

        Array unsupportedArray = mock(Array.class);
        when(unsupportedArray.getArray()).thenReturn(new String[]{"bad"});
        ResultSet rsUnsupported = mockResultSet("Go", null, unsupportedArray);
        assertThat(mapper.mapRow(rsUnsupported, 3).embedding()).isNull();
        verify(unsupportedArray).free();
    }

    @Test
    void lastSyncedAtAndDistinctRoleKeysHandleEmptyNullAndPresentRows() throws SQLException {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        CvJobPostingRepository repository = new CvJobPostingRepository(jdbc);
        Instant now = Instant.now();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<RowMapper<Timestamp>> tsMapper = ArgumentCaptor.forClass(RowMapper.class);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), tsMapper.capture()))
                .thenReturn(List.of())
                .thenReturn(Collections.singletonList(null))
                .thenReturn(List.of(Timestamp.from(now)))
                .thenReturn(List.of())
                .thenReturn(Collections.singletonList(null))
                .thenReturn(List.of(Timestamp.from(now)));

        assertThat(repository.lastSyncedAtForRole("java")).isEmpty();
        assertThat(repository.lastSyncedAtForRole("java")).isEmpty();
        assertThat(repository.lastSyncedAtForRole("java")).contains(now);

        assertThat(repository.lastSyncedAtAny()).isEmpty();
        assertThat(repository.lastSyncedAtAny()).isEmpty();
        assertThat(repository.lastSyncedAtAny()).contains(now);

        ResultSet tsRs = mock(ResultSet.class);
        when(tsRs.getTimestamp(1)).thenReturn(Timestamp.from(now));
        assertThat(tsMapper.getAllValues().get(0).mapRow(tsRs, 0)).isEqualTo(Timestamp.from(now));
        assertThat(tsMapper.getAllValues().get(3).mapRow(tsRs, 0)).isEqualTo(Timestamp.from(now));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<RowMapper<String>> roleMapper = ArgumentCaptor.forClass(RowMapper.class);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), roleMapper.capture()))
                .thenReturn(List.of("java", "react"));
        assertThat(repository.findDistinctRoleKeys(5)).containsExactly("java", "react");
        ResultSet roleRs = mock(ResultSet.class);
        when(roleRs.getString(1)).thenReturn("java");
        assertThat(roleMapper.getValue().mapRow(roleRs, 0)).isEqualTo("java");
    }

    private static ResultSet mockResultSet(String tags, Timestamp publishedAt, Array embedding) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("source")).thenReturn("TopCV");
        when(rs.getString("external_id")).thenReturn("ext-1");
        when(rs.getString("title")).thenReturn("Java Dev");
        when(rs.getString("company")).thenReturn("VNG");
        when(rs.getString("location")).thenReturn("HCMC");
        when(rs.getString("salary")).thenReturn("$1000");
        when(rs.getString("work_mode")).thenReturn("Hybrid");
        when(rs.getString("tags")).thenReturn(tags);
        when(rs.getString("description")).thenReturn("Backend");
        when(rs.getString("apply_url")).thenReturn("https://ex/1");
        when(rs.getTimestamp("published_at")).thenReturn(publishedAt);
        when(rs.getArray("embedding")).thenReturn(embedding);
        when(rs.getString("embedding_model")).thenReturn(embedding == null ? null : "gemini-embedding-001");
        return rs;
    }
}
