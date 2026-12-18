package com.flowcortex.user.totp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.infrastructure.AppUserRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;
import org.springframework.jdbc.core.RowMapper;

class TotpRepositoriesAndDevSeedTest {

    private static final Instant NOW = Instant.parse("2026-10-29T00:00:00Z");

    @Test
    @SuppressWarnings("unchecked")
    void loginChallengeRepositoryDelegatesAllOperations() throws SQLException {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LoginChallengeRepository repo = new LoginChallengeRepository(jdbc);
        UUID userId = UUID.randomUUID();
        UUID id = UUID.randomUUID();

        UUID inserted = repo.insert(userId, "hash", true, ChallengeOrigin.PASSWORD, NOW.plusSeconds(60));
        assertThat(inserted).isNotNull();
        verify(jdbc).update(anyString(), eq(inserted), eq(userId), eq("hash"), eq(true), eq("password"),
                eq(Timestamp.from(NOW.plusSeconds(60))));

        when(jdbc.query(anyString(), any(RowMapper.class), eq("hash"), eq(Timestamp.from(NOW)), eq(5)))
                .thenAnswer(inv -> {
                    RowMapper<LoginChallenge> mapper = inv.getArgument(1);
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getObject("id", UUID.class)).thenReturn(id);
                    when(rs.getObject("user_id", UUID.class)).thenReturn(userId);
                    when(rs.getBoolean("remember_me")).thenReturn(true);
                    when(rs.getString("origin")).thenReturn("google");
                    when(rs.getTimestamp("expires_at")).thenReturn(Timestamp.from(NOW.plusSeconds(60)));
                    when(rs.getInt("failed_codes")).thenReturn(1);
                    return List.of(mapper.mapRow(rs, 0));
                });

        Optional<LoginChallenge> found = repo.findLive("hash", NOW, 5);
        assertThat(found).isPresent();
        assertThat(found.get().origin()).isEqualTo(ChallengeOrigin.GOOGLE);

        when(jdbc.update(anyString(), eq(Timestamp.from(NOW)), eq(id), eq(Timestamp.from(NOW)), eq(5)))
                .thenReturn(1, 0);
        assertThat(repo.spend(id, NOW, 5)).isTrue();
        assertThat(repo.spend(id, NOW, 5)).isFalse();

        when(jdbc.query(anyString(), any(RowMapper.class), eq(id), eq(Timestamp.from(NOW)), eq(5)))
                .thenAnswer(inv -> {
                    RowMapper<Integer> mapper = inv.getArgument(1);
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getInt("failed_codes")).thenReturn(2);
                    return List.of(mapper.mapRow(rs, 0));
                });
        assertThat(repo.recordWrongCode(id, NOW, 5)).isEqualTo(3);

        when(jdbc.update(anyString(), eq(userId))).thenReturn(2);
        assertThat(repo.deleteLiveFor(userId)).isEqualTo(2);

        when(jdbc.update(anyString(), eq(Timestamp.from(NOW)))).thenReturn(4);
        assertThat(repo.deleteDead(NOW)).isEqualTo(4);
    }

    @Test
    @SuppressWarnings("unchecked")
    void userTotpRepositoryDelegatesAllOperations() throws SQLException {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UserTotpRepository repo = new UserTotpRepository(jdbc);
        UUID userId = UUID.randomUUID();

        when(jdbc.query(anyString(), any(RowMapper.class), eq(userId))).thenAnswer(inv -> {
            RowMapper<UserTotp> mapper = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("user_id", UUID.class)).thenReturn(userId);
            when(rs.getString("secret_encrypted")).thenReturn("enc");
            when(rs.getTimestamp("enabled_at")).thenReturn(Timestamp.from(NOW));
            when(rs.getObject("last_used_step", Long.class)).thenReturn(10L);
            when(rs.getInt("failed_attempts")).thenReturn(1);
            when(rs.getTimestamp("locked_until")).thenReturn(null);
            return List.of(mapper.mapRow(rs, 0));
        });

        assertThat(repo.findByUserId(userId)).isPresent();
        assertThat(repo.findForUpdate(userId)).isPresent();

        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(userId))).thenReturn(true);
        assertThat(repo.isEnabled(userId)).isTrue();

        when(jdbc.update(anyString(), eq(userId), eq("enc"))).thenReturn(1);
        assertThat(repo.savePending(userId, "enc")).isEqualTo(1);

        when(jdbc.update(anyString(), eq(5L), eq(userId))).thenReturn(1);
        assertThat(repo.enable(userId, 5L)).isEqualTo(1);

        when(jdbc.update(anyString(), eq(6L), eq(userId), eq(6L), eq(Timestamp.from(NOW)))).thenReturn(1);
        assertThat(repo.claimStep(userId, 6L, NOW)).isEqualTo(1);

        when(jdbc.query(anyString(), any(RowMapper.class), eq(5), eq(5), eq(Timestamp.from(NOW.plusSeconds(60))),
                eq(Timestamp.from(NOW)), eq(userId), eq(Timestamp.from(NOW)))).thenAnswer(inv -> {
                    RowMapper<UserTotpRepository.FailureCount> mapper = inv.getArgument(1);
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getInt("failed_attempts")).thenReturn(0);
                    when(rs.getTimestamp("locked_until")).thenReturn(Timestamp.from(NOW.plusSeconds(60)));
                    return List.of(mapper.mapRow(rs, 0));
                });
        assertThat(repo.recordFailure(userId, 5, NOW.plusSeconds(60), NOW)).isPresent();

        repo.resetFailures(userId);
        verify(jdbc).update(anyString(), eq(userId));

        when(jdbc.update("DELETE FROM user_totp WHERE user_id = ?", userId)).thenReturn(1);
        assertThat(repo.delete(userId)).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void recoveryCodeRepositoryDelegatesAllOperations() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        RecoveryCodeRepository repo = new RecoveryCodeRepository(jdbc);
        UUID userId = UUID.randomUUID();
        List<RecoveryCodeRepository.KeyedHash> hashes = List.of(new RecoveryCodeRepository.KeyedHash("k1", "h1"));

        repo.replaceAll(userId, hashes);
        verify(jdbc).update("DELETE FROM user_recovery_code WHERE user_id = ?", userId);
        verify(jdbc).batchUpdate(anyString(), eq(hashes), eq(1), any(ParameterizedPreparedStatementSetter.class));

        when(jdbc.update(anyString(), eq(userId), eq("k1"), eq("h1"), eq(userId), eq(Timestamp.from(NOW))))
                .thenReturn(1, 0);
        assertThat(repo.consume(userId, "k1", "h1", NOW)).isTrue();
        assertThat(repo.consume(userId, "k1", "h1", NOW)).isFalse();

        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(userId))).thenReturn(3, (Integer) null);
        assertThat(repo.countFor(userId)).isEqualTo(3);
        assertThat(repo.countFor(userId)).isZero();
    }

    @Test
    void devTotpSeedAndPropertiesAndChallengeOrigin() {
        AppUserRepository users = mock(AppUserRepository.class);
        UserTotpRepository totps = mock(UserTotpRepository.class);
        String key = Base64.getEncoder().encodeToString(new byte[32]);
        TotpProperties props = new TotpProperties(Map.of(), "k1", false, 5, Duration.ofMinutes(5),
                Duration.ofMinutes(5), 5, "FlowCortex", key);
        assertThat(props.keys()).containsEntry("k1", key);
        assertThat(props.isCurrentKeyInTheRing()).isTrue();

        Map<String, String> dirtyKeys = new HashMap<>();
        dirtyKeys.put("k1", key);
        dirtyKeys.put("blank", "  ");
        dirtyKeys.put("null", null);
        TotpProperties cleaned = new TotpProperties(dirtyKeys, "k1", false, 5, Duration.ofMinutes(5),
                Duration.ofMinutes(5), 5, "FlowCortex", null);
        assertThat(cleaned.keys()).containsOnlyKeys("k1");

        assertThatThrownBy(() -> new TotpProperties(Map.of("k1", key), "k1", false, 5,
                Duration.ofSeconds(10), Duration.ofMinutes(5), 5, "I", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TotpProperties(Map.of("k1", key), "k1", false, 5,
                Duration.ofMinutes(5), Duration.ZERO, 5, "I", null))
                .isInstanceOf(IllegalArgumentException.class);

        TotpSecretCipher cipher = new TotpSecretCipher(props);
        DevTotpSeed seed = new DevTotpSeed(users, totps, cipher);

        assertThatThrownBy(() -> seed.enrollWithSecret("a@b.c", " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> seed.enrollWithSecret("a@b.c", null))
                .isInstanceOf(IllegalArgumentException.class);

        when(users.findIdByEmail("missing@b.c")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> seed.enrollWithSecret("missing@b.c", "JBSWY3DPEHPK3PXP"))
                .isInstanceOf(IllegalStateException.class);

        UUID userId = UUID.randomUUID();
        when(users.findIdByEmail("a@b.c")).thenReturn(Optional.of(userId));
        when(totps.isEnabled(userId)).thenReturn(true, false);
        assertThat(seed.enrollWithSecret("a@b.c", "JBSWY3DPEHPK3PXP")).isFalse();

        when(totps.enable(userId, 0)).thenReturn(1);
        assertThat(seed.enrollWithSecret("a@b.c", "JBSWY3DPEHPK3PXP")).isTrue();
        verify(totps).savePending(eq(userId), anyString());

        assertThat(ChallengeOrigin.fromColumn("link")).isEqualTo(ChallengeOrigin.LINK);
        assertThatThrownBy(() -> ChallengeOrigin.fromColumn("bad"))
                .isInstanceOf(IllegalStateException.class);
    }
}
