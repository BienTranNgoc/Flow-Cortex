import {
  keepPreviousData,
  useMutation,
  useQuery,
  useQueryClient,
  type QueryClient,
} from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import {
  ApiError,
  authHeaders,
  deleteWorkflowSchedule,
  getWorkflowSchedule,
  listSchedules,
  listWorkflowScheduleRuns,
  pauseWorkflowSchedule,
  resumeWorkflowSchedule,
  runWorkflowScheduleNow,
  setWorkflowSchedule,
  unwrap,
  type ListSchedulesStatus,
  type ScheduleResponse,
  type SetScheduleRequest,
} from '@flow-cortex/api-client';
import { useFeatures } from '../../app/useFeatures';

/** Fires and schedules per page; the server caps the size at 100. */
export const SCHEDULES_PAGE_SIZE = 20;
/** The fire history of an open panel is read again at this interval (design D-12). */
export const FIRES_REFETCH_MS = 15_000;

/** Sub-resources of a workflow live under `['workflows', id, ...]`; the cross-workflow list under `['schedules']` (D-3). */
export const scheduleKeys = {
  one: (workflowId: string) => ['workflows', workflowId, 'schedule'] as const,
  fires: (workflowId: string) => ['workflows', workflowId, 'scheduleFires'] as const,
  firesPage: (workflowId: string, page: number) =>
    ['workflows', workflowId, 'scheduleFires', page] as const,
  mineRoot: ['schedules'] as const,
  mine: (status: ListSchedulesStatus | undefined, page: number) =>
    ['schedules', status ?? 'all', page] as const,
};

/**
 * The caller's schedule of a workflow, or `null` when there is none (404): the panel then shows the
 * empty form and no alert. Disabled while the `schedules` switch is off or still unread, so no
 * request goes out then.
 */
export function useScheduleQuery(workflowId: string, enabled = true) {
  const on = useFeatures().schedules;
  return useQuery({
    queryKey: scheduleKeys.one(workflowId),
    queryFn: async (): Promise<ScheduleResponse | null> => {
      try {
        return await unwrap(getWorkflowSchedule(workflowId, authHeaders()));
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return null;
        throw error;
      }
    },
    enabled: on && enabled && workflowId !== '',
  });
}

/** Page `page` (from 0) of the fires, newest first; page 0 is read again every 15 s while the panel is mounted. */
export function useScheduleFires(workflowId: string, page: number, enabled = true) {
  const on = useFeatures().schedules;
  return useQuery({
    queryKey: scheduleKeys.firesPage(workflowId, page),
    queryFn: () =>
      unwrap(
        listWorkflowScheduleRuns(workflowId, { page, size: SCHEDULES_PAGE_SIZE }, authHeaders()),
      ),
    enabled: on && enabled && workflowId !== '',
    refetchInterval: page === 0 ? FIRES_REFETCH_MS : false,
    placeholderData: keepPreviousData,
  });
}

/** The caller's schedules across workflows, 20 per page, optionally of one status. */
export function useMySchedules(status: ListSchedulesStatus | undefined, page: number) {
  const on = useFeatures().schedules;
  return useQuery({
    queryKey: scheduleKeys.mine(status, page),
    queryFn: () =>
      unwrap(
        listSchedules(
          status
            ? { status, page, size: SCHEDULES_PAGE_SIZE }
            : { page, size: SCHEDULES_PAGE_SIZE },
          authHeaders(),
        ),
      ),
    enabled: on,
    placeholderData: keepPreviousData,
  });
}

/** A write changed the schedule: store the answer and mark the cross-workflow list stale. */
function stored(client: QueryClient, workflowId: string, schedule: ScheduleResponse | null) {
  client.setQueryData(scheduleKeys.one(workflowId), schedule);
  return client.invalidateQueries({ queryKey: scheduleKeys.mineRoot });
}

export function useSetSchedule(workflowId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: SetScheduleRequest) =>
      unwrap(setWorkflowSchedule(workflowId, body, authHeaders())),
    onSuccess: (schedule) => stored(client, workflowId, schedule),
  });
}

/** Deletes the schedule; its fires stay, so the fire history is not touched. */
export function useDeleteSchedule(workflowId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => unwrap(deleteWorkflowSchedule(workflowId, authHeaders())),
    onSuccess: () => stored(client, workflowId, null),
  });
}

export function usePauseSchedule(workflowId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => unwrap(pauseWorkflowSchedule(workflowId, authHeaders())),
    onSuccess: (schedule) => stored(client, workflowId, schedule),
  });
}

export function useResumeSchedule(workflowId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => unwrap(resumeWorkflowSchedule(workflowId, authHeaders())),
    onSuccess: (schedule) => stored(client, workflowId, schedule),
  });
}

/** Starts one run with the schedule's input now and opens its page on 201; the fire history is read again. */
export function useRunScheduleNow(workflowId: string) {
  const client = useQueryClient();
  const navigate = useNavigate();
  return useMutation({
    mutationFn: () => unwrap(runWorkflowScheduleNow(workflowId, authHeaders())),
    onSuccess: (run) => {
      void client.invalidateQueries({ queryKey: scheduleKeys.fires(workflowId) });
      if (run.id) navigate(`/workflows/${run.workflowId ?? workflowId}/runs/${run.id}`);
    },
  });
}

/** Pause or resume one row of the schedules page, by the workflow the row names. */
export function useToggleScheduleStatus() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ workflowId, pause }: { workflowId: string; pause: boolean }) =>
      unwrap(
        pause
          ? pauseWorkflowSchedule(workflowId, authHeaders())
          : resumeWorkflowSchedule(workflowId, authHeaders()),
      ),
    onSuccess: (schedule, { workflowId }) => stored(client, workflowId, schedule),
  });
}
