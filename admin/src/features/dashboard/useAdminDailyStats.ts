import { authHeaders, getAdminRunsDailyStats, unwrap } from '@flow-cortex/api-client';
import { useQuery } from '@tanstack/react-query';
import { z } from 'zod';

export type DailyWindow = 7 | 14 | 30;

const dailyStatsSchema = z.array(
  z
    .object({
      day: z.string().date(),
      runs: z.number().int().nonnegative(),
      failed: z.number().int().nonnegative(),
    })
    .refine(({ failed, runs }) => failed <= runs),
);

export function useAdminDailyStats(days: DailyWindow, enabled = true) {
  return useQuery({
    queryKey: ['admin', 'runs', 'daily-stats', days],
    queryFn: async () =>
      dailyStatsSchema
        .length(days)
        .parse(await unwrap(getAdminRunsDailyStats({ days }, authHeaders()))),
    enabled,
  });
}
