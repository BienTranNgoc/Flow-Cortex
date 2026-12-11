import { useCallback, useRef, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  builderAddStep,
  builderDeleteStep,
  builderReorderSteps,
  builderUpdateStep,
  type StepCreateBody,
  type StepEditBody,
} from './builderApi';
import { invalidateWorkflow } from './builderKeys';

/**
 * One write at a time per workflow: the server serializes writes anyway, and an autosave that
 * overlapped a reorder would only produce a needless 409. A failed job releases the queue.
 */
export function useWriteQueue() {
  const tail = useRef<Promise<unknown>>(Promise.resolve());
  return useCallback(<T>(job: () => Promise<T>): Promise<T> => {
    const result = tail.current.then(job);
    tail.current = result.then(
      () => undefined,
      () => undefined,
    );
    return result;
  }, []);
}

export function useBuilderSteps(workflowId: string) {
  const queryClient = useQueryClient();
  const enqueue = useWriteQueue();
  const [optimisticIds, setOptimisticIds] = useState<string[] | null>(null);
  // Several quick moves overlap; the optimistic order is dropped only when the last one settles.
  const reorders = useRef(0);
  const refresh = () => invalidateWorkflow(queryClient, workflowId);

  const add = useMutation({
    mutationFn: (body: StepCreateBody) => enqueue(() => builderAddStep(workflowId, body)),
    onSuccess: refresh,
  });
  const edit = useMutation({
    mutationFn: (vars: { stepId: string; body: StepEditBody }) =>
      enqueue(() => builderUpdateStep(workflowId, vars.stepId, vars.body)),
    onSuccess: refresh,
  });
  const remove = useMutation({
    mutationFn: (stepId: string) => enqueue(() => builderDeleteStep(workflowId, stepId)),
    onSuccess: refresh,
  });
  const reorder = useMutation({
    mutationFn: (stepIds: string[]) => enqueue(() => builderReorderSteps(workflowId, stepIds)),
    onMutate: (stepIds) => {
      reorders.current += 1;
      setOptimisticIds(stepIds);
    },
    onSuccess: refresh,
    onSettled: () => {
      reorders.current -= 1;
      if (reorders.current === 0) setOptimisticIds(null);
    },
  });

  return { add, edit, remove, reorder, optimisticIds, enqueue };
}
