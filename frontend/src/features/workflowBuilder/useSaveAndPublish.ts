import { useRef } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useSaveVersion, useSetPublishedVersion } from '../workflow/useVersions';
import { builderUpdateWorkflow } from './builderApi';
import { invalidateWorkflow } from './builderKeys';

/** The version is saved but the pointer move or the status change after it failed (WB-607). */
export class HalfPublishedError extends Error {
  readonly version: number;

  constructor(version: number) {
    super(`Version ${version} is saved but not published`);
    this.version = version;
  }
}

type Enqueue = <T>(job: () => Promise<T>) => Promise<T>;

/**
 * "Save current draft and publish it": settle the step text still waiting, save a version, move the
 * pointer to it, then publish the workflow. The calls are the shared version hooks, sent one after
 * the other through the page's write queue. When the save is taken and a later call fails,
 * `retry` repeats only what is left and never saves a second version.
 */
export function useSaveAndPublish(
  workflowId: string,
  flush: () => Promise<void>,
  enqueue: Enqueue,
) {
  const queryClient = useQueryClient();
  const save = useSaveVersion(workflowId);
  const move = useSetPublishedVersion(workflowId);
  const saved = useRef<{ id: string; version: number } | null>(null);

  const finish = async (info: { id: string; version: number }) => {
    try {
      await enqueue(() => move.mutateAsync(info.id));
      await enqueue(() => builderUpdateWorkflow(workflowId, { status: 'published' }));
    } catch {
      throw new HalfPublishedError(info.version);
    }
    saved.current = null;
    await invalidateWorkflow(queryClient, workflowId);
  };

  return {
    /** Rejects with whatever `flush` rejects with, the save's error, or a `HalfPublishedError`. */
    run: async () => {
      await flush();
      const { version } = await enqueue(() => save.mutateAsync(''));
      saved.current = { id: version.id, version: version.version };
      await finish(saved.current);
    },
    /** Repeats the pointer move and the publish after a `HalfPublishedError`. */
    retry: async () => {
      if (saved.current) await finish(saved.current);
    },
  };
}
