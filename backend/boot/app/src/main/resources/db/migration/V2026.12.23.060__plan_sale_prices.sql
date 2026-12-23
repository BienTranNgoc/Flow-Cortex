-- Plan catalogue of 2026-12-22: new names, copy, monthly prices and credits for the four tiers, and sale
-- prices that run for the time of a campaign, seeded with Holiday Sale.
--
-- A sale price belongs to one price version, so a new list price never inherits an old sale.
--
-- To undo (revert the code too), in one transaction, only while nothing else references the new versions. The
-- copy of the earlier catalogue is in the seed of V2026.11.26.610: put name, name_en, tagline_vi, tagline_en,
-- marketing_features and popular back from it with UPDATE.
--   BEGIN;
--   DROP TABLE pricing_sale_price, price_campaign;
--   WITH removed AS (
--       DELETE FROM pricing_tier_version WHERE retired_at IS NULL AND billing_cycle = 'monthly'
--           AND tier_id IN ('free', 'basic', 'advanced', 'professional')
--       RETURNING tier_id, effective_from)
--   UPDATE pricing_tier_version v SET retired_at = NULL FROM removed
--   WHERE v.tier_id = removed.tier_id AND v.billing_cycle = 'monthly' AND v.retired_at = removed.effective_from;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.23.060';
--   COMMIT;

-- now() is the same instant for the whole transaction.
UPDATE pricing_tier_version SET retired_at = now()
WHERE billing_cycle = 'monthly' AND retired_at IS NULL AND tier_id IN ('free', 'basic', 'advanced', 'professional');

INSERT INTO pricing_tier_version (tier_id, billing_cycle, price_vnd, included_credits_per_month, effective_from) VALUES
    ('free', 'monthly', 0, 0, now()),
    ('basic', 'monthly', 799000, 140000, now()),
    ('advanced', 'monthly', 1999000, 350000, now()),
    ('professional', 'monthly', 5199000, 950000, now());

UPDATE pricing_tier SET name = 'Miễn phí', name_en = 'Free',
    tagline_vi = 'Dùng thử workflow và tạo video quảng cáo đầu tiên của bạn',
    tagline_en = 'Try workflows and create your first ad videos',
    marketing_features = '{"vi":["Sử dụng trong 30 ngày kể từ khi đăng ký tài khoản","Tối đa 2 video quảng cáo","Dùng thư viện workflow cơ bản"],"en":["Use within 30 days of account sign-up","Up to 2 videos","Access the basic workflow library"]}',
    popular = false, updated_at = now()
WHERE id = 'free';

UPDATE pricing_tier SET name = 'Cơ bản', name_en = 'Starter',
    tagline_vi = 'Dành cho cá nhân muốn tự động hóa các công việc lặp lại mỗi ngày',
    tagline_en = 'For individuals automating repetitive daily tasks',
    marketing_features = '{"vi":["Tối đa 33 video mỗi tháng","Dùng toàn bộ thư viện workflow","Các model AI tiêu chuẩn"],"en":["Up to 33 videos per month","Access the full workflow library","Standard AI models"]}',
    popular = false, updated_at = now()
WHERE id = 'basic';

UPDATE pricing_tier SET name = 'Chuyên nghiệp', name_en = 'Professional',
    tagline_vi = 'Dành cho nhu cầu lớn, vận hành ổn định và ưu tiên xử lý',
    tagline_en = 'For high-volume needs and stable runs with priority processing',
    marketing_features = '{"vi":["Tối đa 229 video mỗi tháng","Xử lý nhiều tác vụ cùng lúc, được ưu tiên xử lý","Truy cập các model AI cao cấp"],"en":["Up to 229 videos per month","Handle multiple tasks at once with priority processing","Access premium AI models"]}',
    popular = false, updated_at = now()
WHERE id = 'professional';

-- Last: only one tier may hold the popular mark.
UPDATE pricing_tier SET name = 'Nâng cao', name_en = 'Advanced',
    tagline_vi = 'Dành cho người cần xử lý nhiều tác vụ cùng lúc, mỗi ngày',
    tagline_en = 'For people handling multiple tasks at once, every day',
    marketing_features = '{"vi":["Tối đa 84 video mỗi tháng","Xử lý nhiều tác vụ cùng lúc","Các model AI cao cấp hơn"],"en":["Up to 84 videos per month","Handle multiple tasks at once","More advanced AI models"]}',
    popular = true, updated_at = now()
WHERE id = 'advanced';

CREATE TABLE price_campaign (
    slug      TEXT        PRIMARY KEY,
    name      TEXT        NOT NULL,
    name_en   TEXT        NOT NULL,
    starts_at TIMESTAMPTZ NOT NULL,
    ends_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT price_campaign_period_check CHECK (ends_at > starts_at)
);

CREATE TABLE pricing_sale_price (
    version_id    UUID   NOT NULL REFERENCES pricing_tier_version (id),
    campaign_slug TEXT   NOT NULL REFERENCES price_campaign (slug),
    price_vnd     BIGINT NOT NULL,
    PRIMARY KEY (version_id, campaign_slug),
    CONSTRAINT pricing_sale_price_price_check CHECK (price_vnd > 0)
);

INSERT INTO price_campaign (slug, name, name_en, starts_at, ends_at) VALUES
    ('hs2026', 'Holiday Sale', 'Holiday Sale', '2026-12-04T17:00:00Z', '2027-01-05T16:59:00Z');

INSERT INTO pricing_sale_price (version_id, campaign_slug, price_vnd)
SELECT v.id, 'hs2026', s.price_vnd
FROM (VALUES ('basic', 449000), ('advanced', 1099000), ('professional', 2699000)) AS s (tier_id, price_vnd)
JOIN pricing_tier_version v ON v.tier_id = s.tier_id AND v.billing_cycle = 'monthly' AND v.retired_at IS NULL;
