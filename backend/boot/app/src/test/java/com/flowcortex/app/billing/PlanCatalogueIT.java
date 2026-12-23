package com.flowcortex.app.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.billing.catalog.CatalogueReader;
import com.flowcortex.billing.catalog.CatalogueReader.CycleRow;
import com.flowcortex.billing.catalog.CatalogueReader.PlanRow;
import com.flowcortex.billing.catalog.CatalogueReader.SaleRow;
import com.flowcortex.billing.catalog.CatalogueReader.TopupRow;
import com.flowcortex.billing.catalog.TierOrder;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The Postgres container is shared by the whole :boot:app run, so seeded rows are never changed outside a
 * rolled-back transaction: every case that writes does so inside {@link #rolledBack}.
 */
@SpringBootTest
class PlanCatalogueIT extends AbstractPostgresBootTest {

    private static final Instant STARTS = Instant.parse("2026-12-04T17:00:00Z");
    private static final Instant ENDS = Instant.parse("2027-01-05T16:59:00Z");
    private static final Instant DURING = Instant.parse("2026-12-22T00:00:00Z");
    private static final Instant AFTER = Instant.parse("2027-02-01T00:00:00Z");

    /** Reads after the seeded campaign, so no case depends on the day it runs. */
    private CatalogueReader reader;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private void rolledBack(Runnable work) {
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            work.run();
        });
    }

    @BeforeEach
    void readAfterTheCampaign() {
        reader = readerAt(AFTER);
    }

    private CatalogueReader readerAt(Instant now) {
        return new CatalogueReader(new NamedParameterJdbcTemplate(jdbc), Clock.fixed(now, ZoneOffset.UTC));
    }

    private PlanRow plan(String id) {
        return reader.readPlans().stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow();
    }

    private SaleRow saleAt(Instant now, String tier) {
        return readerAt(now).readPlans().stream().filter(p -> p.id().equals(tier)).findFirst().orElseThrow()
                .cycles().getFirst().sale();
    }

    private static CycleRow cycle(String billingCycle, long priceVnd, long credits) {
        return new CycleRow(billingCycle, priceVnd, credits, null);
    }

    private static SaleRow holidaySale(long priceVnd) {
        return new SaleRow(priceVnd, "hs2026", "Holiday Sale", "Holiday Sale", STARTS, ENDS);
    }

    private void insertCampaign(String slug, String startsAt, String endsAt) {
        jdbc.update("INSERT INTO price_campaign (slug, name, name_en, starts_at, ends_at) "
                + "VALUES (?, ?, ?, ?::timestamptz, ?::timestamptz)", slug, slug, slug, startsAt, endsAt);
    }

    private void insertSale(String tier, String campaign, long priceVnd) {
        jdbc.update("INSERT INTO pricing_sale_price (version_id, campaign_slug, price_vnd) "
                + "SELECT id, ?, ? FROM pricing_tier_version WHERE tier_id = ? AND billing_cycle = 'monthly' "
                + "AND retired_at IS NULL", campaign, priceVnd, tier);
    }

    private void insertTier(String id, int sortOrder, boolean active) {
        jdbc.update("INSERT INTO pricing_tier (id, name, sort_order, is_active) VALUES (?, ?, ?, ?)", id, id,
                sortOrder, active);
    }

    @Test
    void theSeededCatalogueHasFourTiersFourMonthlyVersionsAndThreePackagesOnSale() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pricing_tier", Long.class)).isEqualTo(4);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM pricing_tier_version WHERE billing_cycle = 'monthly' AND retired_at IS NULL",
                Long.class)).isEqualTo(4);
        assertThat(jdbc.queryForList(
                "SELECT price_vnd FROM pricing_tier_version WHERE retired_at IS NOT NULL ORDER BY price_vnd",
                Long.class)).containsExactly(0L, 849_000L, 2_499_000L, 5_799_000L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pricing_tier_version", Long.class)).isEqualTo(8);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM topup_package WHERE active", Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM topup_package WHERE NOT active", Long.class))
                .isEqualTo(8);
        assertThat(jdbc.queryForList("SELECT id FROM pricing_tier WHERE popular", String.class))
                .containsExactly("advanced");
        assertThat(TierOrder.violations(reader.readOrderableTiers())).isEmpty();
    }

    @Test
    void theSeededTiersCarryXoodPricesCreditsAndCopy() {
        assertThat(reader.readPlans())
                .extracting(PlanRow::id, p -> p.cycles().stream()
                        .map(c -> tuple(c.billingCycle(), c.priceVnd(), c.includedCreditsPerMonth())).toList())
                .containsExactly(
                        tuple("free", List.of(tuple("monthly", 0L, 0L))),
                        tuple("basic", List.of(tuple("monthly", 799_000L, 140_000L))),
                        tuple("advanced", List.of(tuple("monthly", 1_999_000L, 350_000L))),
                        tuple("professional", List.of(tuple("monthly", 5_199_000L, 950_000L))));
        assertThat(reader.readPlans())
                .extracting(PlanRow::name, PlanRow::nameEn, PlanRow::popular, PlanRow::taglineVi, PlanRow::taglineEn)
                .containsExactly(
                        tuple("Miễn phí", "Free", false,
                                "Dùng thử workflow và tạo video quảng cáo đầu tiên của bạn",
                                "Try workflows and create your first ad videos"),
                        tuple("Cơ bản", "Starter", false,
                                "Dành cho cá nhân muốn tự động hóa các công việc lặp lại mỗi ngày",
                                "For individuals automating repetitive daily tasks"),
                        tuple("Nâng cao", "Advanced", true,
                                "Dành cho người cần xử lý nhiều tác vụ cùng lúc, mỗi ngày",
                                "For people handling multiple tasks at once, every day"),
                        tuple("Chuyên nghiệp", "Professional", false,
                                "Dành cho nhu cầu lớn, vận hành ổn định và ưu tiên xử lý",
                                "For high-volume needs and stable runs with priority processing"));
        assertThat(plan("free").marketing().vi()).containsExactly(
                "Sử dụng trong 30 ngày kể từ khi đăng ký tài khoản", "Tối đa 2 video quảng cáo",
                "Dùng thư viện workflow cơ bản");
        assertThat(plan("free").marketing().en()).containsExactly("Use within 30 days of account sign-up",
                "Up to 2 videos", "Access the basic workflow library");
        assertThat(plan("basic").marketing().vi()).containsExactly("Tối đa 33 video mỗi tháng",
                "Dùng toàn bộ thư viện workflow", "Các model AI tiêu chuẩn");
        assertThat(plan("basic").marketing().en()).containsExactly("Up to 33 videos per month",
                "Access the full workflow library", "Standard AI models");
        assertThat(plan("advanced").marketing().vi()).containsExactly("Tối đa 84 video mỗi tháng",
                "Xử lý nhiều tác vụ cùng lúc", "Các model AI cao cấp hơn");
        assertThat(plan("advanced").marketing().en()).containsExactly("Up to 84 videos per month",
                "Handle multiple tasks at once", "More advanced AI models");
        assertThat(plan("professional").marketing().vi()).containsExactly("Tối đa 229 video mỗi tháng",
                "Xử lý nhiều tác vụ cùng lúc, được ưu tiên xử lý", "Truy cập các model AI cao cấp");
        assertThat(plan("professional").marketing().en()).containsExactly("Up to 229 videos per month",
                "Handle multiple tasks at once with priority processing", "Access premium AI models");
    }

    @Test
    void theHolidaySaleRunsFromItsFirstToItsLastInstant() {
        for (Instant now : List.of(STARTS, DURING, ENDS)) {
            assertThat(saleAt(now, "basic")).isEqualTo(holidaySale(449_000));
            assertThat(saleAt(now, "advanced")).isEqualTo(holidaySale(1_099_000));
            assertThat(saleAt(now, "professional")).isEqualTo(holidaySale(2_699_000));
            assertThat(saleAt(now, "free")).isNull();
        }
        for (Instant now : List.of(STARTS.minusMillis(1), ENDS.plusMillis(1))) {
            for (String tier : List.of("free", "basic", "advanced", "professional")) {
                assertThat(saleAt(now, tier)).isNull();
            }
        }
    }

    @Test
    void aSaleAtOrAboveItsListPriceIsIgnored() {
        rolledBack(() -> {
            insertCampaign("later", "2027-01-20T00:00:00Z", "2027-03-01T00:00:00Z");
            insertSale("basic", "later", 799_000);
            insertSale("advanced", "later", 2_000_000);
            insertSale("professional", "later", 5_198_999);

            assertThat(saleAt(AFTER, "basic")).isNull();
            assertThat(saleAt(AFTER, "advanced")).isNull();
            assertThat(saleAt(AFTER, "professional").priceVnd()).isEqualTo(5_198_999);
        });
    }

    @Test
    void ofTwoRunningCampaignsTheLowestPriceWinsThenTheSlug() {
        rolledBack(() -> {
            insertCampaign("aaa", "2026-12-10T00:00:00Z", "2027-01-01T00:00:00Z");
            insertSale("basic", "aaa", 399_000);
            insertSale("advanced", "aaa", 1_099_000);
            insertSale("professional", "aaa", 2_700_000);

            assertThat(saleAt(DURING, "basic").slug()).isEqualTo("aaa");
            assertThat(saleAt(DURING, "basic").priceVnd()).isEqualTo(399_000);
            assertThat(saleAt(DURING, "advanced").slug()).isEqualTo("aaa");
            assertThat(saleAt(DURING, "professional")).isEqualTo(holidaySale(2_699_000));
            assertThat(readerAt(DURING).readPlans()).allSatisfy(p -> assertThat(p.cycles()).hasSize(1));
        });
    }

    @Test
    void theSeededPackagesAreInOrderWithBothLanguages() {
        List<TopupRow> packages = reader.readTopupPackages();

        assertThat(packages).extracting(TopupRow::name, TopupRow::nameEn, TopupRow::priceVnd, TopupRow::credits,
                TopupRow::groupKey, TopupRow::sortOrder).containsExactly(
                        tuple("Nạp 10.000 credit", "Top up 10,000 credits", 60_000L, 10_000L, null, 1),
                        tuple("Nạp 50.000 credit", "Top up 50,000 credits", 300_000L, 50_000L, null, 2),
                        tuple("Nạp 100.000 credit", "Top up 100,000 credits", 600_000L, 100_000L, null, 3));
        assertThat(packages).extracting(TopupRow::description, TopupRow::descriptionEn).containsExactly(
                tuple("Đang chạy dở mà hết credit. Nạp xong dùng được ngay.",
                        "Ran out of credits mid-run? Top up and keep going."),
                tuple("Tháng này việc nhiều hơn dự tính, nạp thêm cho đủ dùng.",
                        "Busier month than planned? Add what you need."),
                tuple("Dành cho đợt chạy lớn hoặc nhiều khách cùng lúc.", "For big runs or many clients at once."));
        assertThat(packages).extracting(TopupRow::eyebrow, TopupRow::eyebrowEn).containsExactly(
                tuple("KHI CẦN GẤP", "WHEN YOU NEED IT FAST"),
                tuple("KHI VƯỢT HẠN MỨC", "WHEN YOU GO OVER YOUR LIMIT"),
                tuple("KHI CẦN KHỐI LƯỢNG LỚN", "WHEN YOU NEED HIGH VOLUME"));
    }

    static Stream<Consumer<JdbcTemplate>> refusedWrites() {
        return Stream.of(
                db -> db.update("INSERT INTO pricing_tier_version (tier_id, billing_cycle, price_vnd, "
                        + "included_credits_per_month, effective_from) VALUES ('basic', 'weekly', 1, 1, now())"),
                db -> db.update("INSERT INTO pricing_tier_version (tier_id, billing_cycle, price_vnd, "
                        + "included_credits_per_month, effective_from) VALUES ('basic', 'yearly', -1, 1, now())"),
                db -> db.update("INSERT INTO pricing_tier_version (tier_id, billing_cycle, price_vnd, "
                        + "included_credits_per_month, effective_from) VALUES ('basic', 'yearly', 1, -1, now())"),
                db -> db.update("INSERT INTO pricing_tier_version (tier_id, billing_cycle, price_vnd, "
                        + "included_credits_per_month, effective_from, retired_at) VALUES ('basic', 'yearly', 1, 1, "
                        + "'2026-12-01T00:00:00Z', '2026-11-30T00:00:00Z')"),
                db -> db.update("INSERT INTO pricing_tier_version (tier_id, billing_cycle, price_vnd, "
                        + "included_credits_per_month, effective_from) VALUES ('it_missing', 'monthly', 1, 1, now())"),
                db -> db.update("INSERT INTO topup_package (name, price_vnd, credits) VALUES ('Free', 0, 1)"),
                db -> db.update("INSERT INTO topup_package (name, price_vnd, credits) VALUES ('None', 1, 0)"),
                db -> db.update("INSERT INTO pricing_tier (id, name) VALUES ('Bad-Id', 'Bad')"),
                db -> db.update("INSERT INTO pricing_tier (id, name) VALUES ('blank_name', '   ')"),
                db -> {
                    db.update("UPDATE pricing_tier SET popular = true WHERE id = 'advanced'");
                    db.update("UPDATE pricing_tier SET popular = true WHERE id = 'professional'");
                },
                db -> db.update("INSERT INTO pricing_tier_version (tier_id, billing_cycle, price_vnd, "
                        + "included_credits_per_month, effective_from) VALUES ('basic', 'monthly', 1, 1, now())"),
                db -> db.update("INSERT INTO price_campaign (slug, name, name_en, starts_at, ends_at) "
                        + "VALUES ('empty', 'E', 'E', '2027-02-01T00:00:00Z', '2027-02-01T00:00:00Z')"),
                db -> db.update("INSERT INTO pricing_sale_price (version_id, campaign_slug, price_vnd) "
                        + "SELECT version_id, campaign_slug, price_vnd FROM pricing_sale_price LIMIT 1"),
                db -> db.update("INSERT INTO pricing_sale_price (version_id, campaign_slug, price_vnd) "
                        + "SELECT id, 'hs2026', 0 FROM pricing_tier_version WHERE tier_id = 'free' LIMIT 1"),
                db -> db.update("INSERT INTO pricing_sale_price (version_id, campaign_slug, price_vnd) "
                        + "SELECT id, 'missing', 1 FROM pricing_tier_version WHERE tier_id = 'free' LIMIT 1"),
                db -> db.update("INSERT INTO pricing_sale_price (version_id, campaign_slug, price_vnd) "
                        + "VALUES (gen_random_uuid(), 'hs2026', 1)"));
    }

    @ParameterizedTest
    @MethodSource("refusedWrites")
    void theDatabaseRefusesAnInvalidRow(Consumer<JdbcTemplate> write) {
        assertThatThrownBy(() -> rolledBack(() -> write.accept(jdbc)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aPriceChangeByRetireAndInsertIsSeenByTheListAndTheOrderRule() {
        rolledBack(() -> {
            jdbc.update("UPDATE pricing_tier_version SET retired_at = now() "
                    + "WHERE tier_id = 'basic' AND retired_at IS NULL");
            jdbc.update("INSERT INTO pricing_tier_version (tier_id, billing_cycle, price_vnd, "
                    + "included_credits_per_month, effective_from) VALUES ('basic', 'monthly', 899000, 45000, now())");

            assertThat(plan("basic").cycles()).containsExactly(cycle("monthly", 899_000, 45_000));
            // A new list price does not take over the sale of the price it replaces.
            assertThat(saleAt(DURING, "basic")).isNull();
            assertThat(reader.readOrderableTiers()).filteredOn(t -> t.id().equals("basic"))
                    .singleElement().extracting(t -> t.monthlyPriceVnd().getAsLong()).isEqualTo(899_000L);
        });
    }

    @Test
    void theListHoldsOnlyTiersOnSaleAndUnretiredVersionsMonthlyBeforeYearly() {
        rolledBack(() -> {
            jdbc.update("INSERT INTO pricing_tier_version (tier_id, billing_cycle, price_vnd, "
                    + "included_credits_per_month, effective_from) VALUES ('basic', 'yearly', 10188000, 45000, now())");
            jdbc.update("INSERT INTO pricing_tier_version (tier_id, billing_cycle, price_vnd, "
                    + "included_credits_per_month, effective_from, retired_at) "
                    + "VALUES ('basic', 'monthly', 799000, 45000, now() - interval '2 days', now() - interval '1 day')");
            insertTier("legacy", 1, false);
            jdbc.update("INSERT INTO pricing_tier_version (tier_id, billing_cycle, price_vnd, "
                    + "included_credits_per_month, effective_from) VALUES ('legacy', 'monthly', 1, 1, now())");
            insertTier("team", 4, true);

            List<PlanRow> plans = reader.readPlans();

            assertThat(plans).extracting(PlanRow::id).containsExactly("free", "basic", "advanced", "professional",
                    "team");
            assertThat(plan("basic").cycles()).containsExactly(cycle("monthly", 799_000, 140_000),
                    cycle("yearly", 10_188_000, 45_000));
            assertThat(plan("team").cycles()).isEmpty();
            assertThat(reader.readOrderableTiers()).filteredOn(t -> t.id().equals("team"))
                    .singleElement().extracting(t -> t.monthlyPriceVnd().isEmpty()).isEqualTo(true);
        });
    }

    @Test
    void tiersAtTheSamePositionAreOrderedById() {
        rolledBack(() -> {
            insertTier("tie_b", 9, true);
            insertTier("tie_a", 9, true);

            assertThat(reader.readPlans()).extracting(PlanRow::id).containsExactly("free", "basic", "advanced",
                    "professional", "tie_a", "tie_b");
        });
    }

    @Test
    void packagesAtTheSamePositionAndPriceAreOrderedById() {
        rolledBack(() -> {
            jdbc.update("INSERT INTO topup_package (id, name, price_vnd, credits, sort_order) VALUES "
                    + "('00000000-0000-0000-0000-00000000000b', 'Tie B', 40000, 5000, 1)");
            jdbc.update("INSERT INTO topup_package (id, name, price_vnd, credits, sort_order) VALUES "
                    + "('00000000-0000-0000-0000-00000000000a', 'Tie A', 40000, 5000, 1)");

            assertThat(reader.readTopupPackages()).extracting(TopupRow::name).hasSize(5)
                    .startsWith("Tie A", "Tie B", "Nạp 10.000 credit");
        });
    }

    @Test
    void aMalformedMarketingListReadsAsTheTextEntriesItHolds() {
        rolledBack(() -> {
            jdbc.update("UPDATE pricing_tier SET marketing_features = '{\"vi\": [\"45.000 Credit/tháng\", 7]}'::jsonb "
                    + "WHERE id = 'basic'");

            assertThat(plan("basic").marketing().vi()).containsExactly("45.000 Credit/tháng");
            assertThat(plan("basic").marketing().en()).isEmpty();
        });
    }

    @Test
    void anOffSalePackageIsAbsentAndTiesBreakByPriceThenId() {
        rolledBack(() -> {
            jdbc.update("UPDATE topup_package SET active = false WHERE name = 'Nạp 50.000 credit'");
            jdbc.update("INSERT INTO topup_package (name, price_vnd, credits, sort_order) VALUES ('Cheaper', 40000, 5000, 1)");

            assertThat(reader.readTopupPackages()).extracting(TopupRow::name).hasSize(3)
                    .startsWith("Cheaper", "Nạp 10.000 credit").doesNotContain("Nạp 50.000 credit");
        });
    }
}
