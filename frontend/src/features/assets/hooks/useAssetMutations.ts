import {
  ApiError,
  authHeaders,
  bulkUpdateAssets,
  getAssetDownloadUrl,
  trashAsset,
  unwrap,
  updateAsset,
  type AssetBulkBody,
  type AssetPatchBody,
  type AssetUserResponse,
} from '@flow-cortex/api-client';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  assetKeys,
  inUseEntities,
  invalidateAssets,
  isInUse,
  patchCachedItem,
  restoreCache,
} from '../assetsApi';
import { startDownload } from '../assetDownload';

function favoriteOnly(patch: AssetPatchBody): patch is AssetPatchBody & { favorite: boolean } {
  return patch.favorite !== undefined && patch.title === undefined && patch.tags === undefined;
}

/**
 * Edits title, favourite or tags. A favourite toggle shows at once and is put back when the server
 * refuses; a title or tags change waits for the answer, which is the truth (tags are folded there).
 */
export function useUpdateAsset() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, patch }: { id: string; patch: AssetPatchBody }) =>
      unwrap(updateAsset(id, patch, authHeaders())),
    onMutate: async ({ id, patch }) => {
      if (!favoriteOnly(patch)) return undefined;
      await client.cancelQueries({
        queryKey: assetKeys.root,
        predicate: (query) => query.queryKey[1] !== 'view-url',
      });
      return {
        snapshot: patchCachedItem(client, id, (item) => ({ ...item, favorite: patch.favorite })),
      };
    },
    onError: (_error, _variables, context) => {
      if (context) restoreCache(client, context.snapshot);
    },
    onSuccess: (item, { id }) => {
      patchCachedItem(client, id, () => item);
    },
    onSettled: () => {
      void invalidateAssets(client);
    },
  });
}

export type TrashOutcome =
  { outcome: 'trashed' } | { outcome: 'inUse'; entities: AssetUserResponse[] };

/**
 * Moves an asset to the Trash. A 409 `asset.inUse` is an answer, not a failure: it comes back as
 * `inUse` with the entities that hold the asset, and the same call with `force` moves it anyway.
 */
export function useTrashAsset() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({ id, force }: { id: string; force?: boolean }): Promise<TrashOutcome> => {
      try {
        await unwrap(trashAsset(id, force ? { force: true } : undefined, authHeaders()));
        return { outcome: 'trashed' };
      } catch (error) {
        if (error instanceof ApiError && isInUse(error)) {
          return { outcome: 'inUse', entities: inUseEntities(error) };
        }
        throw error;
      }
    },
    onSuccess: (result) => {
      if (result.outcome === 'trashed') void invalidateAssets(client);
    },
  });
}

/** One action over up to 200 assets; the answer lists what was done (`succeeded`) and what was not (`skipped`). */
export function useBulkAssets() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: AssetBulkBody) => unwrap(bulkUpdateAssets(body, authHeaders())),
    onSettled: () => {
      void invalidateAssets(client);
    },
  });
}

/** Asks for a download link and starts the download with it. */
export function useDownloadAsset() {
  return useMutation({
    mutationFn: async ({ id, title }: { id: string; title: string }) => {
      const link = await unwrap(getAssetDownloadUrl(id, authHeaders()));
      startDownload(link.url, title);
    },
  });
}

/** The i18n key of what a failed download link request means: gone (410), storage down (503), or anything else. */
export function downloadErrorKey(error: unknown): string {
  if (error instanceof ApiError && error.status === 410) return 'assets.errors.downloadGone';
  if (error instanceof ApiError && error.status === 503) return 'assets.errors.downloadUnavailable';
  return 'assets.errors.downloadFailed';
}
