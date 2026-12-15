package com.flowcortex.app.credit;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.credit.api.CreditAccounts;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/** With credits off (the default) a video operation step is allowed and writes no ledger row. */
@Testcontainers
@SpringBootTest(properties = "flowcortex.credits.enabled=false")
class VideoOpsCreditsOffIT extends AbstractPostgresBootTest {

    @Autowired
    private CreditAccounts creditAccounts;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aVideoOperationStepIsAllowedAndWritesNothing() {
        UUID runId = UUID.randomUUID();

        assertThat(creditAccounts.debitForStep(UUID.randomUUID(), runId, UUID.randomUUID(), (short) 1, "flip"))
                .isTrue();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM credit_ledger WHERE run_id = ?", Long.class, runId))
                .isZero();
    }
}
