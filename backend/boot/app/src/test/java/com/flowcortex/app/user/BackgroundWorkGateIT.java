package com.flowcortex.app.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.BackgroundWorkGate;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Who may have background work started for them, read from the real schema. */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class BackgroundWorkGateIT extends AbstractUserModuleIT {

    @Autowired
    private BackgroundWorkGate gate;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID member(String prefix) {
        return userService.createInitialAdmin(uniqueEmail(prefix), "password123", prefix).id();
    }

    private void requestDeletion(UUID id, Instant requestedAt, Instant scheduledAt) {
        jdbc.update("UPDATE app_user SET deletion_requested_at = ?, deletion_scheduled_at = ? WHERE id = ?",
                Timestamp.from(requestedAt), Timestamp.from(scheduledAt), id);
    }

    @Test
    void anActiveAccountIsAllowed() {
        UUID id = member("gate-active");

        assertThat(gate.allowed(List.of(id))).containsExactly(id);
    }

    @Test
    void aSuspendedAccountIsNot() {
        UUID id = member("gate-suspended");
        jdbc.update("UPDATE app_user SET status = 'SUSPENDED' WHERE id = ?", id);

        assertThat(gate.allowed(List.of(id))).isEmpty();
    }

    @Test
    void anAccountWithAPendingDeletionRequestIsNot() {
        UUID id = member("gate-pending");
        Instant now = Instant.now();
        requestDeletion(id, now, now.plus(30, ChronoUnit.DAYS));

        assertThat(gate.allowed(List.of(id))).isEmpty();
    }

    @Test
    void anAccountWhoseGraceExpiredIsNot() {
        UUID id = member("gate-expired");
        Instant now = Instant.now();
        requestDeletion(id, now.minus(40, ChronoUnit.DAYS), now.minus(10, ChronoUnit.DAYS));

        assertThat(gate.allowed(List.of(id))).isEmpty();
    }

    @Test
    void aCancelledRequestIsAllowedAgain() {
        UUID id = member("gate-cancelled");
        Instant now = Instant.now();
        requestDeletion(id, now, now.plus(30, ChronoUnit.DAYS));
        jdbc.update("UPDATE app_user SET deletion_requested_at = NULL, deletion_scheduled_at = NULL WHERE id = ?", id);

        assertThat(gate.allowed(List.of(id))).containsExactly(id);
    }

    @Test
    void anUnknownIdIsNotAllowed() {
        assertThat(gate.allowed(List.of(UUID.randomUUID()))).isEmpty();
    }

    @Test
    void anEmptyInputAnswersEmpty() {
        assertThat(gate.allowed(List.of())).isEmpty();
    }

    @Test
    void onlyTheAskedIdsAreAnswered() {
        UUID asked = member("gate-asked");
        member("gate-not-asked");
        List<UUID> ids = new ArrayList<>(List.of(asked));
        for (int i = 0; i < 499; i++) {
            ids.add(UUID.randomUUID());
        }

        Set<UUID> allowed = gate.allowed(ids);

        assertThat(allowed).containsExactly(asked);
    }
}
