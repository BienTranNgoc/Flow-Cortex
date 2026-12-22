package com.flowcortex.app.cvcheck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.cvcheck.application.CvCheckMetering;
import com.flowcortex.cvcheck.application.CvCheckMetering.Capability;
import com.flowcortex.cvcheck.application.CvCheckMetering.Charge;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The CV check charge against the real wallet, ledger, rate card and quota table, with credits on. */
@Testcontainers
@SpringBootTest(properties = "flowcortex.credits.enabled=true")
class CvCheckMeteringIT extends AbstractPostgresBootTest {

    @Autowired
    private CvCheckMetering metering;

    @Autowired
    private CreditAccounts credits;

    @Autowired
    private JdbcTemplate jdbc;

    private final UUID member = UUID.randomUUID();

    @AfterEach
    void removeWhatTheTestAdded() {
        jdbc.update("DELETE FROM cv_check_quota_usage WHERE subject_key LIKE ?", "%:" + member);
        jdbc.update("DELETE FROM credit_ledger WHERE user_id = ?", member);
        jdbc.update("DELETE FROM credit_wallet WHERE user_id = ?", member);
    }

    private void fund(long balance) {
        jdbc.update("INSERT INTO credit_wallet (user_id, balance) VALUES (?, ?)", member, balance);
    }

    private long balance() {
        return credits.balance(member);
    }

    private int used(Capability capability) {
        return jdbc.queryForList("SELECT count FROM cv_check_quota_usage WHERE subject_key = ?", Integer.class,
                capability.name().toLowerCase() + ":" + member).stream().findFirst().orElse(0);
    }

    @Test
    void aCvEvaluationCostsThreeCreditsAndAJobRecommendationOne() {
        assertThat(credits.estimate(List.of("evaluate_cv"))).isEqualTo(3);
        assertThat(credits.estimate(List.of("recommend_jobs"))).isEqualTo(1);
    }

    @Test
    void aChargeTakesTheCreditsAndCountsTheCallAndARefundGivesBothBack() {
        fund(10);

        Charge charge = metering.charge(member, Capability.CHECK);

        assertThat(balance()).isEqualTo(7);
        assertThat(used(Capability.CHECK)).isEqualTo(1);

        metering.refund(charge);

        assertThat(balance()).isEqualTo(10);
        assertThat(used(Capability.CHECK)).isZero();
    }

    @Test
    void refundingTheCreditsTwiceGivesThemBackOnce() {
        fund(10);
        Charge charge = metering.charge(member, Capability.CHECK);

        metering.refundCredits(charge);
        metering.refundCredits(charge);

        assertThat(balance()).isEqualTo(10);
        assertThat(used(Capability.CHECK)).isEqualTo(1);
    }

    @Test
    void aMemberWhoCannotPayIsRefusedAndNeitherCreditsNorQuotaMove() {
        fund(2);

        assertThatThrownBy(() -> metering.charge(member, Capability.CHECK))
                .isInstanceOfSatisfying(InsufficientCreditsException.class, e -> {
                    assertThat(e.balance()).isEqualTo(2);
                    assertThat(e.required()).isEqualTo(3);
                });

        assertThat(balance()).isEqualTo(2);
        assertThat(used(Capability.CHECK)).isZero();
    }

    @Test
    void theDailyQuotaStopsTheCallAfterItsLimitWithoutChargingIt() {
        fund(1_000);
        for (int i = 0; i < 20; i++) {
            metering.charge(member, Capability.CHECK);
        }

        assertThatThrownBy(() -> metering.charge(member, Capability.CHECK))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(e.getReason()).isEqualTo("cv-check-quota");
                });

        assertThat(balance()).isEqualTo(1_000 - 20 * 3);
        assertThat(used(Capability.CHECK)).isEqualTo(20);
    }
}
