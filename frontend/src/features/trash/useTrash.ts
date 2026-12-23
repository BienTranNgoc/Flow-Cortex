import {
  emptyTrash,
  listTrash,
  purgeTrashItems,
  restoreTrashItems,
  unwrap,
  type ListTrashParams,
  type TrashItemKey,
} from '@flow-cortex/api-client';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

export function useTrashListQuery(params: ListTrashParams) {
  return useQuery({
    queryKey: ['trash', params],
    queryFn: () => unwrap(listTrash(params)),
  });
}

function useInvalidateAfterTrash() {
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: ['trash'] });
    void queryClient.invalidateQueries({ queryKey: ['assets'] });
    void queryClient.invalidateQueries({ queryKey: ['entities'] });
    void queryClient.invalidateQueries({ queryKey: ['workflows'] });
    void queryClient.invalidateQueries({ queryKey: ['drive'] });
  };
}

export function useRestoreTrashMutation() {
  const invalidate = useInvalidateAfterTrash();
  return useMutation({
    mutationFn: (items: readonly TrashItemKey[]) =>
      unwrap(restoreTrashItems({ items: [...items] })),
    onSuccess: invalidate,
  });
}

export function usePurgeTrashMutation() {
  const invalidate = useInvalidateAfterTrash();
  return useMutation({
    mutationFn: (items: readonly TrashItemKey[]) =>
      unwrap(purgeTrashItems({ items: [...items] })),
    onSuccess: invalidate,
  });
}

export function useEmptyTrashMutation() {
  const invalidate = useInvalidateAfterTrash();
  return useMutation({
    mutationFn: () => unwrap(emptyTrash()),
    onSuccess: invalidate,
  });
}
