package com.flowcortex.trend.taxonomy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.trend.taxonomy.TaxonomyStore.CategoryRow;
import com.flowcortex.trend.taxonomy.TaxonomyStore.Kind;
import com.flowcortex.trend.taxonomy.TaxonomyStore.TagRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class TaxonomyStoreTest {

    private NamedParameterJdbcTemplate jdbc;
    private JdbcOperations ops;
    private TaxonomyStore store;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        ops = mock(JdbcOperations.class);
        when(jdbc.getJdbcOperations()).thenReturn(ops);
        store = new TaxonomyStore(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void listAndInsertAndUpdateMapCategoryAndTagRows() throws SQLException {
        UUID tagId = UUID.randomUUID();
        ResultSet catRs = mock(ResultSet.class);
        when(catRs.getString("key")).thenReturn("tech");
        when(catRs.getString("name_vi")).thenReturn("Cong nghe");
        when(catRs.getString("name_en")).thenReturn("Tech");
        when(catRs.getInt("display_order")).thenReturn(0);
        when(catRs.getBoolean("visible")).thenReturn(true);

        ResultSet tagRs = mock(ResultSet.class);
        when(tagRs.getObject("id", UUID.class)).thenReturn(tagId);
        when(tagRs.getString("name_vi")).thenReturn("AI");
        when(tagRs.getString("name_en")).thenReturn("AI");
        when(tagRs.getInt("display_order")).thenReturn(1);
        when(tagRs.getBoolean("visible")).thenReturn(true);

        when(jdbc.query(anyString(), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<CategoryRow>) inv.getArgument(1)).mapRow(catRs, 0)))
                .thenAnswer(inv -> List.of(((RowMapper<TagRow>) inv.getArgument(1)).mapRow(tagRs, 0)));

        assertThat(store.listCategories())
                .containsExactly(new CategoryRow("tech", "Cong nghe", "Tech", 0, true));
        assertThat(store.listTags())
                .containsExactly(new TagRow(tagId, "AI", "AI", 1, true));

        CategoryRow cat = new CategoryRow("tech", "Cong nghe", "Tech", 0, true);
        TagRow tag = new TagRow(tagId, "AI", "AI", 1, true);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(cat))
                .thenReturn(List.of(tag))
                .thenReturn(List.of(cat))
                .thenReturn(List.of(tag));

        assertThat(store.insertCategory("tech", "Cong nghe", "Tech")).contains(cat);
        assertThat(store.insertTag(tagId, "AI", "AI")).isEqualTo(tag);
        assertThat(store.updateCategory("tech", "Cong nghe", null, true)).contains(cat);
        assertThat(store.updateTag(tagId, null, "AI", false)).contains(tag);
    }

    @Test
    void countAndDeleteHandleNullAndZeroCounts() {
        when(ops.queryForObject(anyString(), eq(Integer.class)))
                .thenReturn(3)
                .thenReturn(null);

        assertThat(store.countCategories()).isEqualTo(3);
        assertThat(store.countTags()).isEqualTo(0);

        when(jdbc.update(anyString(), any(MapSqlParameterSource.class)))
                .thenReturn(1)
                .thenReturn(0)
                .thenReturn(1)
                .thenReturn(0);

        assertThat(store.deleteCategory("tech")).isTrue();
        assertThat(store.deleteCategory("missing")).isFalse();
        assertThat(store.deleteTag(UUID.randomUUID())).isTrue();
        assertThat(store.deleteTag(UUID.randomUUID())).isFalse();
    }

    @Test
    void reorderUpdatesWhenSetMatchesAndSkipsOnMismatch() {
        when(ops.queryForList(anyString(), eq(String.class)))
                .thenReturn(List.of("a", "b"))
                .thenReturn(List.of("a", "b"))
                .thenReturn(List.of("a", "b"));

        assertThat(store.reorder(Kind.CATEGORY, List.of("a"))).isFalse();
        assertThat(store.reorder(Kind.TAG, List.of("a", "c"))).isFalse();
        verify(jdbc, never()).batchUpdate(anyString(), any(SqlParameterSource[].class));

        assertThat(store.reorder(Kind.CATEGORY, List.of("b", "a"))).isTrue();
        verify(jdbc).batchUpdate(anyString(), any(SqlParameterSource[].class));
    }
}
