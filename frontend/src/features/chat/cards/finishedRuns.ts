import { authHeaders, listRuns, unwrap, type ChatMessage, type RunResponse } from '@flow-cortex/api-client';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { isLiveRunStatus } from '../../workflow/useRunEvents';

/** The most runs one page of the run history holds. */
const PAGE_SIZE = 100;
/** A run starts shortly before its message is stored; the margin covers a slow start and clock differences. */
const MARGIN_MS = 10 * 60_000;
const FINISHED: ReadonlySet<string> = new Set(['completed', 'error', 'cancelled']);

/**
 * What the run history says about a thread's run before its steps are loaded: the status it finished with,
 * `null` while the history is being read, `undefined` for a run it does not list as finished.
 */
export type ListedStatus = string | null | undefined;

/** The time span that holds the start of every run in the thread; `null` when it has none with a time. */
export function runsWindow(messages: readonly ChatMessage[]): { from: string; to: string } | null {
  const times = messages
    .filter((message) => message.kind === 'run')
    .map((message) => Date.parse(message.createdAt ?? ''))
    .filter((time) => !Number.isNaN(time));
  if (times.length === 0) return null;
  return {
    from: new Date(Math.min(...times) - MARGIN_MS).toISOString(),
    to: new Date(Math.max(...times) + MARGIN_MS).toISOString(),
  };
}

/** Whether a run's steps load without being asked for: it is not known to be finished, or it runs again. */
export function loadsUnasked(listed: ListedStatus, run: RunResponse | undefined): boolean {
  return listed === undefined || isLiveRunStatus(run?.status, run?.steps);
}

/**
 * Tells the finished runs of a thread apart with one read of the run history, which carries no steps. A run
 * the history does not return (past its page, or a failed read) counts as not finished, so it loads.
 */
export function useFinishedRuns(messages: readonly ChatMessage[]): (runId: string) => ListedStatus {
  const window = useMemo(() => runsWindow(messages), [messages]);
  const { data, isPending } = useQuery({
    queryKey: ['run-history', 'thread', window],
    queryFn: () => unwrap(listRuns({ page: 0, size: PAGE_SIZE, ...window }, authHeaders())),
    enabled: window !== null,
    placeholderData: keepPreviousData,
  });
  const checking = window !== null && isPending;
  return useMemo(() => {
    const finished = new Map(
      data?.items.filter((run) => FINISHED.has(run.status)).map((run) => [run.id, run.status]),
    );
    return (runId) => (checking ? null : finished.get(runId));
  }, [checking, data]);
}
