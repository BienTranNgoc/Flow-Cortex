import {
  keepPreviousData,
  useMutation,
  useQuery,
  useQueryClient,
  type QueryClient,
} from '@tanstack/react-query';
import {
  authHeaders,
  cancelBatch,
  createBatch,
  getBatch,
  listBatchRows,
  listBatches,
  pauseBatch,
  resumeBatch,
  retryBatch,
  unwrap,
  type BatchResponse,
  type CreateBatchRequest,
  type ListBatchRowsStatus,
  type ListBatchesStatus,
} from '@flow-cortex/api-client';

/** Batches per page of the list. */
export const BATCHES_PAGE_SIZE = 20;
/** Rows per page of the detail table. */
export const BATCH_ROWS_PAGE_SIZE = 50;
/** An unfinished batch and its shown rows page are read again at this interval (design D-12). */
export const BATCH_REFETCH_MS = 5000;

/** The cross-workflow lists live under `['batches', 'list', ...]`, one batch under `['batches', id]` (design D-3). */
export const batchKeys = {
  root: ['batches'] as const,
  listRoot: ['batches', 'list'] as const,
  list: (workflowId: string | undefined, status: ListBatchesStatus | undefined, page: number) =>
    ['batches', 'list', workflowId ?? 'all', status ?? 'all', page] as const,
  one: (batchId: string) => ['batches', batchId] as const,
  rows: (batchId: string, status: ListBatchRowsStatus | undefined, page: number) =>
    ['batches', batchId, 'rows', status ?? 'all', page] as const,
};

/** A batch is still moving while it is running or paused; a finished one never changes. */
export function isUnfinished(status: BatchResponse['status'] | undefined): boolean {
  return status === 'running' || status === 'paused';
}

/** Rows that will not change any more: the value of the progress bar. */
export function finishedRows(batch: BatchResponse): number {
  return batch.completedRows + batch.failedRows + batch.cancelledRows;
}

/** The caller's batches, newest first, 20 per page, optionally of one workflow and of one status. */
export function useBatchList(
  workflowId: string | undefined,
  status: ListBatchesStatus | undefined,
  page: number,
) {
  return useQuery({
    queryKey: batchKeys.list(workflowId, status, page),
    queryFn: () =>
      unwrap(
        listBatches(
          {
            ...(workflowId ? { workflowId } : {}),
            ...(status ? { status } : {}),
            page,
            size: BATCHES_PAGE_SIZE,
          },
          authHeaders(),
        ),
      ),
    placeholderData: keepPreviousData,
  });
}

/** One batch; read again every 5 s while it is running or paused and never after it finished. */
export function useBatchQuery(batchId: string) {
  return useQuery({
    queryKey: batchKeys.one(batchId),
    queryFn: () => unwrap(getBatch(batchId, authHeaders())),
    enabled: batchId !== '',
    refetchInterval: (query) => (isUnfinished(query.state.data?.status) ? BATCH_REFETCH_MS : false),
  });
}

/** Page `page` (from 0) of a batch's rows, in row order; read again every 5 s while `polling` is true. */
export function useBatchRows(
  batchId: string,
  status: ListBatchRowsStatus | undefined,
  page: number,
  polling: boolean,
) {
  return useQuery({
    queryKey: batchKeys.rows(batchId, status, page),
    queryFn: () =>
      unwrap(
        listBatchRows(
          batchId,
          { ...(status ? { status } : {}), page, size: BATCH_ROWS_PAGE_SIZE },
          authHeaders(),
        ),
      ),
    enabled: batchId !== '',
    refetchInterval: polling ? BATCH_REFETCH_MS : false,
    placeholderData: keepPreviousData,
  });
}

/**
 * The id of the batch that retried `parentId`, found by `parentBatchId` in the list of the same
 * workflow, never by reading a message. A child is newer than its parent, so the newest-first
 * scan ends at the parent itself.
 */
export async function findChildBatchId(
  workflowId: string,
  parentId: string,
): Promise<string | undefined> {
  const size = 100;
  for (let page = 0; ; page += 1) {
    const result = await unwrap(listBatches({ workflowId, page, size }, authHeaders()));
    const child = result.items.find((batch) => batch.parentBatchId === parentId);
    if (child) return child.id;
    const reachedParent = result.items.some((batch) => batch.id === parentId);
    if (reachedParent || result.items.length < size || (page + 1) * size >= result.total) {
      return undefined;
    }
  }
}

/** The id of the retry batch of `batch`, `null` when there is none; looked up only for a finished batch that has failed rows. */
export function useChildBatchId(batch: BatchResponse | undefined) {
  const wanted = batch !== undefined && !isUnfinished(batch.status) && batch.failedRows > 0;
  return useQuery({
    queryKey: [...batchKeys.one(batch?.id ?? ''), 'child'] as const,
    queryFn: async () => (await findChildBatchId(batch?.workflowId ?? '', batch?.id ?? '')) ?? null,
    enabled: wanted,
  });
}

/** A write answered with the batch: store it where the detail page reads it and mark the lists stale. */
function stored(client: QueryClient, batch: BatchResponse) {
  client.setQueryData(batchKeys.one(batch.id), batch);
  return Promise.all([
    client.invalidateQueries({ queryKey: batchKeys.listRoot }),
    client.invalidateQueries({ queryKey: [...batchKeys.one(batch.id), 'rows'] }),
  ]);
}

/** Starts a batch of one workflow; the caller opens the answer on 201. */
export function useCreateBatch(workflowId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: CreateBatchRequest) => unwrap(createBatch(workflowId, body, authHeaders())),
    onSuccess: (batch) => stored(client, batch),
  });
}

function useBatchAction(run: () => Promise<BatchResponse>) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: run,
    onSuccess: (batch) => stored(client, batch),
  });
}

export function usePauseBatch(batchId: string) {
  return useBatchAction(() => unwrap(pauseBatch(batchId, authHeaders())));
}

export function useResumeBatch(batchId: string) {
  return useBatchAction(() => unwrap(resumeBatch(batchId, authHeaders())));
}

export function useCancelBatch(batchId: string) {
  return useBatchAction(() => unwrap(cancelBatch(batchId, authHeaders())));
}

/**
 * Retries the failed rows as a new batch whose `parentBatchId` is this one; the caller opens the answer on 201.
 * `true` once the member agreed to send the rows' messages again.
 */
export function useRetryBatch(batchId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (acknowledgeRepeat: boolean) =>
      unwrap(
        retryBatch(batchId, acknowledgeRepeat ? { acknowledgeRepeat } : undefined, authHeaders()),
      ),
    onSuccess: (batch) => stored(client, batch),
  });
}
