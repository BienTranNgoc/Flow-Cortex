import { listBillingPlans, unwrap } from '@flow-cortex/api-client';
import { useQuery } from '@tanstack/react-query';

/** How long the header button and the sale strip keep an answer. */
export const PLANS_PROMO_STALE_MS = 5 * 60_000;

export function usePlans(staleTime?: number, enabled = true) {
  return useQuery({
    queryKey: ['billing', 'plans'],
    queryFn: async () => (await unwrap(listBillingPlans())).data,
    enabled,
    ...(staleTime === undefined ? {} : { staleTime }),
  });
}
