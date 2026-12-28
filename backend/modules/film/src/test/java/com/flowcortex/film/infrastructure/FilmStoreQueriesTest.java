package com.flowcortex.film.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.Films;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class FilmStoreQueriesTest {

    @Test
    @SuppressWarnings("unchecked")
    void aListOfTwentyFourFilmsTakesAsManyQueriesAsAListOfOne() {
        assertThat(queries(1)).isEqualTo(6);
        assertThat(queries(24)).isEqualTo(6);
    }

    @SuppressWarnings("unchecked")
    private static int queries(int films) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        List<Film> rows = IntStream.range(0, films).mapToObj(i -> new Films().content().film()).toList();
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn((List) rows);

        assertThat(new FilmStore(jdbc).readNewest(UUID.randomUUID(), 24)).hasSize(films);

        return mockingDetails(jdbc).getInvocations().size();
    }
}
