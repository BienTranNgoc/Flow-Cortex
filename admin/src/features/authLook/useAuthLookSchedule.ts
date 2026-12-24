import {
  authHeaders,
  getAdminAuthLook,
  listAuthLookHistory,
  unwrap,
  type AdminAuthLook,
} from '@flow-cortex/api-client';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { unwrapSupport } from '../support/unwrapSupport';
import { saveDraft, type Draft } from './draft';

export const HISTORY_PAGE_SIZE = 20;

const SCHEDULE_KEY = ['admin', 'auth-look'] as const;
const HISTORY_KEY = [...SCHEDULE_KEY, 'history'] as const;

export function useSchedule() {
  return useQuery({
    queryKey: SCHEDULE_KEY,
    queryFn: () => unwrapSupport(getAdminAuthLook(authHeaders())),
    // A period starts and ends by the clock, so an open page reads again to stay truthful.
    refetchInterval: 60_000,
  });
}

export function useScheduleHistory(page: number) {
  return useQuery({
    queryKey: [...HISTORY_KEY, page],
    queryFn: () =>
      unwrapSupport(listAuthLookHistory({ page, size: HISTORY_PAGE_SIZE }, authHeaders())),
    placeholderData: keepPreviousData,
  });
}

/** Re-reads the schedule and its history, after a refusal showed the page is behind. */
export function useReloadSchedule() {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: SCHEDULE_KEY });
}

export interface ScheduleWrite {
  readonly send: () => Promise<{ status: number; data: unknown }>;
  /** Kept for the next visit when the session turns out to have ended. */
  readonly draft: Draft;
}

/** Every write answers with the schedule after it. */
export function useScheduleWrite() {
  const queryClient = useQueryClient();
  const reload = useReloadSchedule();
  return useMutation({
    mutationFn: async ({ send, draft }: ScheduleWrite) => {
      const response = await send();
      // Stored here: the signed-out redirect may unmount the page before the error is handled.
      if (response.status === 401) saveDraft(draft);
      return (await unwrap(Promise.resolve(response))) as AdminAuthLook;
    },
    onSuccess: (view) => {
      queryClient.setQueryData(SCHEDULE_KEY, view);
      void queryClient.invalidateQueries({ queryKey: HISTORY_KEY });
    },
    onError: () => void reload(),
  });
}
