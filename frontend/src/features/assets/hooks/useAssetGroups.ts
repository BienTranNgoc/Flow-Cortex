import {
  authHeaders,
  listAssetGroups,
  unwrap,
  type AssetGroupPageResponse,
  type ListAssetGroupsParams,
} from '@flow-cortex/api-client';
import { useInfiniteQuery } from '@tanstack/react-query';
import { GROUPS_PAGE_SIZE, ITEMS_PER_GROUP, assetKeys } from '../assetsApi';

interface GroupPage {
  page: number;
  mark?: string;
}

/** The grouped library: groups of the active filters, page by page with the `mark` of page 1. */
export function useAssetGroups(params: ListAssetGroupsParams, enabled = true) {
  const query = useInfiniteQuery({
    queryKey: assetKeys.groups(params),
    initialPageParam: { page: 1 } as GroupPage,
    queryFn: ({ pageParam }): Promise<AssetGroupPageResponse> =>
      unwrap(
        listAssetGroups(
          {
            ...params,
            page: pageParam.page,
            pageSize: GROUPS_PAGE_SIZE,
            itemsPerGroup: ITEMS_PER_GROUP,
            ...(pageParam.mark ? { mark: pageParam.mark } : {}),
          },
          authHeaders(),
        ),
      ),
    getNextPageParam: (last, pages): GroupPage | undefined => {
      const loaded = pages.reduce((sum, page) => sum + page.groups.length, 0);
      return loaded < last.meta.totalGroups
        ? { page: pages.length + 1, mark: pages[0]?.meta.mark ?? '' }
        : undefined;
    },
    enabled,
  });
  return { ...query, groups: (query.data?.pages ?? []).flatMap((page) => page.groups) };
}
