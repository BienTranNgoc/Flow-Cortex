import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  authHeaders,
  listTrash,
  purgeTrashItems,
  restoreTrashItems,
  unwrap,
  type ListTrashSort,
  type TrashItemKey,
} from '@flow-cortex/api-client';
import { assetKeys } from '../assets/assetsApi';

export const TRASH_PAGE_SIZE = 20;

const TRASH_KEY = ['trash'] as const;

export interface TrashFilters {
  /** One item type, or every type. */
  readonly type: string | null;
  readonly sort: ListTrashSort;
  readonly page: number;
}

export function useTrashList({ type, sort, page }: TrashFilters) {
  return useQuery({
    queryKey: [...TRASH_KEY, { type, sort, page }],
    queryFn: () =>
      unwrap(
        listTrash(
          { sort, page, size: TRASH_PAGE_SIZE, ...(type === null ? {} : { type }) },
          authHeaders(),
        ),
      ),
    placeholderData: keepPreviousData,
  });
}

/** One item a call, so a refusal comes back as an error that carries the server's reason. */
export function useTrashAction(action: 'restore' | 'purge') {
  const queryClient = useQueryClient();
  const send = action === 'restore' ? restoreTrashItems : purgeTrashItems;
  return useMutation({
    mutationFn: ({ type, id }: TrashItemKey) =>
      unwrap(send({ items: [{ type, id }] }, authHeaders())),
    // An item someone else already handled is refused and gone, so the list reloads either way.
    onSettled: () => queryClient.invalidateQueries({ queryKey: TRASH_KEY }),
    onSuccess: () => {
      if (action === 'purge') return;
      void queryClient.invalidateQueries({ queryKey: ['workflows'] });
      void queryClient.invalidateQueries({ queryKey: assetKeys.root });
      void queryClient.invalidateQueries({ queryKey: ['films'] });
    },
  });
}
