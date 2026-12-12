import {
  authHeaders,
  listAssets,
  unwrap,
  type AssetPageResponse,
  type ListAssetsParams,
} from '@flow-cortex/api-client';
import { useInfiniteQuery } from '@tanstack/react-query';
import { ASSET_PAGE_SIZE, assetKeys } from '../assetsApi';

interface ListCursor {
  cursor?: string;
  mark?: string;
}

/**
 * The flat library, newest page last. Page 1 carries no cursor; every later page carries
 * `meta.nextCursor` and the `meta.mark` of page 1, so one walk sees one snapshot.
 */
export function useAssetList(params: ListAssetsParams, enabled = true) {
  const query = useInfiniteQuery({
    queryKey: assetKeys.list(params),
    initialPageParam: {} as ListCursor,
    queryFn: ({ pageParam }): Promise<AssetPageResponse> =>
      unwrap(
        listAssets(
          {
            ...params,
            pageSize: ASSET_PAGE_SIZE,
            ...(pageParam.cursor ? { cursor: pageParam.cursor } : {}),
            ...(pageParam.mark ? { mark: pageParam.mark } : {}),
          },
          authHeaders(),
        ),
      ),
    getNextPageParam: (last, pages): ListCursor | undefined =>
      last.meta.nextCursor
        ? { cursor: last.meta.nextCursor, mark: pages[0]?.meta.mark ?? '' }
        : undefined,
    enabled,
  });
  const pages = query.data?.pages ?? [];
  return {
    ...query,
    items: pages.flatMap((page) => page.items),
    /** Totals and kind counts come from the latest page read. */
    meta: pages.at(-1)?.meta,
  };
}
