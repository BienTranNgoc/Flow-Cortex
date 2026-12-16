package com.flowcortex.cvcheck.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Types;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
}
