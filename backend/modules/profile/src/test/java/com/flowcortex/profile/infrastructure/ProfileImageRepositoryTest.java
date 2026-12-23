package com.flowcortex.profile.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.profile.domain.ProfileImage;
import com.flowcortex.profile.domain.ProfileImage.Role;
import com.flowcortex.profile.domain.ProfileImage.Slot;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class ProfileImageRepositoryTest {

    private NamedParameterJdbcTemplate jdbc;
    private ProfileImageRepository repository;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        repository = new ProfileImageRepository(jdbc);
    }

    @Test
    void ownersAreAskedForOnceAndNeverForNobody() {
        UUID owner = UUID.randomUUID();
        assertThat(repository.findOwnersWithCurrent(List.of(), Slot.AVATAR)).isEmpty();
        verify(jdbc, never()).queryForList(anyString(), any(MapSqlParameterSource.class), eq(UUID.class));

        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(owner));

        assertThat(repository.findOwnersWithCurrent(List.of(owner, UUID.randomUUID()), Slot.AVATAR))
                .containsExactly(owner);
    }

    @Test
    void lockSlotExecutesAdvisoryLock() {
        UUID userId = UUID.randomUUID();
        repository.lockSlot(userId, Slot.AVATAR);

        verify(jdbc).queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Object.class));
    }

    @Test
    void insertPersistsImage() {
        ProfileImage image = new ProfileImage(
                UUID.randomUUID(),
                UUID.randomUUID(),
                Slot.COVER,
                Role.CURRENT,
                "profiles/cover.png",
                "image/png",
                900,
                300,
                12345L,
                Instant.parse("2026-01-01T00:00:00Z"));

        repository.insert(image);

        verify(jdbc).update(anyString(), any(MapSqlParameterSource.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findCurrentMapsRowAndReturnsEmptyWhenMissing() throws SQLException {
        UUID id = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-01-01T00:00:00Z");

        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getObject("user_id", UUID.class)).thenReturn(userId);
        when(rs.getString("slot")).thenReturn("avatar");
        when(rs.getString("role")).thenReturn("current");
        when(rs.getString("object_key")).thenReturn("profiles/avatar.png");
        when(rs.getString("mime_type")).thenReturn("image/png");
        when(rs.getInt("width")).thenReturn(256);
        when(rs.getInt("height")).thenReturn(256);
        when(rs.getLong("bytes")).thenReturn(4096L);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(createdAt));

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<ProfileImage>) inv.getArgument(2)).mapRow(rs, 0)))
                .thenReturn(List.of());

        assertThat(repository.findCurrent(userId, Slot.AVATAR))
                .contains(new ProfileImage(
                        id, userId, Slot.AVATAR, Role.CURRENT,
                        "profiles/avatar.png", "image/png", 256, 256, 4096L, createdAt));
        assertThat(repository.findCurrent(userId, Slot.AVATAR)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void findOriginalsNewestFirstAndDeleteCurrentDelegateToJdbc() {
        UUID userId = UUID.randomUUID();
        ProfileImage original = new ProfileImage(
                UUID.randomUUID(), userId, Slot.AVATAR, Role.ORIGINAL,
                "k", "image/png", 128, 128, 100L, Instant.now());
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(original))
                .thenReturn(List.of());

        assertThat(repository.findOriginalsNewestFirst(userId, Slot.AVATAR, 30)).containsExactly(original);
        assertThat(repository.deleteCurrent(userId, Slot.AVATAR)).isEmpty();
    }

    @Test
    void deleteAllSkipsWhenEmptyAndDeletesWhenNonEmpty() {
        repository.deleteAll(List.of());
        verify(jdbc, never()).update(anyString(), any(MapSqlParameterSource.class));

        repository.deleteAll(List.of(UUID.randomUUID()));
        verify(jdbc).update(anyString(), any(MapSqlParameterSource.class));
    }
}
