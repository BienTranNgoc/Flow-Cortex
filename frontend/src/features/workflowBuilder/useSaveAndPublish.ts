import { useRef } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useSaveVersion, useSetPublishedVersion } from '../workflow/useVersions';
import { builderUpdateWorkflow } from './builderApi';
import { invalidateWorkflow } from './builderKeys';

/** The version is saved but a later call failed (WB-607); `moved` says whether the pointer already names it. */
export class HalfPublishedError extends Error {
  readonly version: number;
  readonly moved: boolean;

  constructor(version: number, moved: boolean) {
    super(`Version ${version} is saved but not published`);
    this.version = version;
    this.moved = moved;
  }
}

type Enqueue = <T>(job: () => Promise<T>) => Promise<T>;

interface Progress {
  readonly id: string;
  readonly version: number;
  /** The workflow is a draft, so its status changes after the pointer moves. */
  readonly publishStatus: boolean;
  moved: boolean;
}

/**
 * "Save current draft and publish it": settle the step text still waiting, save a version, move the
 * pointer to it and, for a draft workflow, set its status to published. A workflow that is already
 * published keeps its status, so members run the old version until the move succeeds. The calls
 * are the shared version hooks, sent one after the other through the page's write queue. When the
 * save is taken and a later call fails, `retry` repeats only the calls not yet answered, never the save.
 */
export function useSaveAndPublish(
  workflowId: string,
  flush: () => Promise<void>,
  enqueue: Enqueue,
) {
  const queryClient = useQueryClient();
  const save = useSaveVersion(workflowId);
  const move = useSetPublishedVersion(workflowId);
  const progress = useRef<Progress | null>(null);

  const finish = async (state: Progress) => {
    try {
      if (!state.moved) {
        await enqueue(() => move.mutateAsync(state.id));
        state.moved = true;
      }
      if (state.publishStatus) {
        await enqueue(() => builderUpdateWorkflow(workflowId, { status: 'published' }));
      }
    } catch {
      throw new HalfPublishedError(state.version, state.moved);
    }
    progress.current = null;
    await invalidateWorkflow(queryClient, workflowId);
  };

  return {
    /** Rejects with whatever `flush` rejects with, the save's error, or a `HalfPublishedError`. */
    run: async (publishStatus: boolean) => {
      await flush();
      const { version } = await enqueue(() => save.mutateAsync(''));
      progress.current = { id: version.id, version: version.version, publishStatus, moved: false };
      await finish(progress.current);
    },
    /** Repeats what a `HalfPublishedError` left undone. */
    retry: async () => {
      if (progress.current) await finish(progress.current);
    },
  };
}
