package com.flowcortex.entity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SqlLikeTest {

    @Test
    void escapesWildcardsAndBackslashes() {
        assertThat(SqlLike.contains("a%b_c\\d")).isEqualTo("%a\\%b\\_c\\\\d%");
        assertThat(SqlLike.prefix("50%_off")).isEqualTo("50\\%\\_off%");
        assertThat(SqlLike.wordStart("sub_1")).isEqualTo("% sub\\_1%");
    }
}
