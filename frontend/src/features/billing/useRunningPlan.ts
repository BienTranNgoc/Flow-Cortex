import { authHeaders, getRunningPlan, unwrap } from '@flow-cortex/api-client';
import { useQuery } from '@tanstack/react-query';
import { RUNNING_PLAN_KEY } from './plans';
import { useTopupsAvailable } from './useTopups';

/**
 * The member's running paid plan: `plan` is null on Free. No data while plan pages are off, the read is on
 * its way or it failed; callers then treat the member as one without a plan.
 */
export function useRunningPlan(wanted = true) {
  const available = useTopupsAvailable();
  return useQuery({
    queryKey: RUNNING_PLAN_KEY,
    queryFn: () => unwrap(getRunningPlan(authHeaders())),
    enabled: available && wanted,
  });
}
