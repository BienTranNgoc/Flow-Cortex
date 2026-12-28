import type { EndedPlan, NextPlan, PlanItem, PlanSale, RunningPlan } from '@flow-cortex/api-client';
import type { FakeReply } from './fakeApi';

export const PLANS = 'GET /api/v1/billing/plans';
export const RUNNING = 'GET /api/v1/billing/plan';

const RUNNING_NAMES = {
  basic: ['Cơ bản', 'Starter'],
  advanced: ['Nâng cao', 'Advanced'],
  professional: ['Chuyên nghiệp', 'Professional'],
} as const;

/**
 * The member's running plan; no argument is a member on Free. Its last seven days begin on 16 January 2027 in
 * Vietnam, so a test that depends on being before or inside them sets the clock.
 */
export const runningPlan = (
  planId?: keyof typeof RUNNING_NAMES,
  overrides: { plan?: Partial<RunningPlan>; next?: NextPlan; ended?: EndedPlan } = {},
): FakeReply => ({
  status: 200,
  body: {
    plan: planId
      ? {
          planId,
          name: RUNNING_NAMES[planId][0],
          nameEn: RUNNING_NAMES[planId][1],
          startedAt: '2026-12-23T03:00:00Z',
          endsAt: '2027-01-23T03:00:00Z',
          paymentId: 'pay1',
          renewalOpensAt: '2027-01-15T17:00:00Z',
          boughtAhead: false,
          ...overrides.plan,
        }
      : null,
    next: overrides.next ?? null,
    ended: overrides.ended ?? null,
  },
});

/** A next period already paid for, starting when the running one ends. */
export const NEXT_STARTER: NextPlan = {
  planId: 'basic',
  name: 'Cơ bản',
  nameEn: 'Starter',
  startsAt: '2027-01-23T03:00:00Z',
  endsAt: '2027-02-23T03:00:00Z',
};

export const ENDED_STARTER: EndedPlan = {
  periodId: 'period1',
  name: 'Cơ bản',
  nameEn: 'Starter',
  endedAt: '2027-01-23T03:00:00Z',
};

export const HOLIDAY_SALE = {
  slug: 'hs2026',
  name: 'Holiday Sale',
  nameEn: 'Holiday Sale',
  startsAt: '2026-12-04T17:00:00Z',
  endsAt: '2027-01-05T16:59:00Z',
};

export const sale = (
  priceVnd: number,
  percent: number,
  campaign: Partial<PlanSale['campaign']> = {},
): PlanSale => ({ priceVnd, percent, campaign: { ...HOLIDAY_SALE, ...campaign } });

function plan(
  id: string,
  name: string,
  nameEn: string,
  priceVnd: number,
  credits: number,
  running: PlanSale | null,
): PlanItem {
  return {
    id,
    name,
    nameEn,
    taglineVi: `Khẩu hiệu ${id}`,
    taglineEn: `Tagline ${id}`,
    marketingFeatures: { vi: [`Quyền lợi ${id}`], en: [`Feature ${id}`] },
    isPopular: id === 'advanced',
    cycles: [
      { billingCycle: 'monthly', priceVnd, includedCreditsPerMonth: credits, sale: running },
    ],
  };
}

/** The offered plans, with the running sale of each paid one unless `onSale` is false. */
export function planList(onSale = true, campaign: Partial<PlanSale['campaign']> = {}): PlanItem[] {
  const running = (priceVnd: number, percent: number) =>
    onSale ? sale(priceVnd, percent, campaign) : null;
  return [
    plan('free', 'Miễn phí', 'Free', 0, 0, null),
    plan('basic', 'Cơ bản', 'Starter', 799000, 140000, running(449000, 44)),
    plan('advanced', 'Nâng cao', 'Advanced', 1999000, 350000, running(1099000, 45)),
    plan('professional', 'Chuyên nghiệp', 'Professional', 5199000, 950000, running(2699000, 48)),
  ];
}

export const plans = (data: PlanItem[] = planList()): FakeReply => ({
  status: 200,
  body: { data },
});
