import {
  ApiError,
  type AssetItemResponse,
  type AssetUsageEntitiesResponse,
  type AssetUserResponse,
  type ListAssetGroupsParams,
  type ListAssetsParams,
} from '@flow-cortex/api-client';
import type { QueryClient } from '@tanstack/react-query';
import type { AssetFilters } from './hooks/useAssetFilters';

/** Assets per flat page. */
export const ASSET_PAGE_SIZE = 48;
/** Groups per page and tiles shown inside each group. */
export const GROUPS_PAGE_SIZE = 10;
export const ITEMS_PER_GROUP = 4;
/** Most assets a bulk action takes (server: 1-200 ids). */
export const MAX_SELECTION = 200;
/** Limits of one asset's title and tags (server-side rules). */
export const TITLE_MAX = 200;
export const TAG_MAX = 40;
export const TAGS_MAX = 20;
export const SEARCH_MAX = 200;

/** Every library query lives under `['assets']`, so one invalidation refreshes list, groups, usage, tags and items. */
export const assetKeys = {
  root: ['assets'] as const,
  list: (params: ListAssetsParams) => ['assets', 'list', params] as const,
  groups: (params: ListAssetGroupsParams) => ['assets', 'groups', params] as const,
  usage: ['assets', 'usage'] as const,
  tags: ['assets', 'tags'] as const,
  item: (id: string) => ['assets', 'item', id] as const,
  viewUrl: (id: string) => ['assets', 'view-url', id] as const,
};

/**
 * Marks every library query stale after a write. The signed view link is left alone: it is a link,
 * not library data, and refetching it would reload a playing file under the member.
 */
export function invalidateAssets(client: QueryClient): Promise<void> {
  return client.invalidateQueries({
    queryKey: assetKeys.root,
    predicate: (query) => query.queryKey[1] !== 'view-url',
  });
}

/** The filters every list and group request shares, in the wire names of the client. */
function sharedParams(filters: AssetFilters) {
  return {
    ...(filters.kind === 'all' ? {} : { kind: filters.kind }),
    ...(filters.source === 'all' ? {} : { source: filters.source }),
    ...(filters.tag === '' ? {} : { tag: filters.tag }),
    ...(filters.favorite ? { favorite: true } : {}),
    ...(filters.time === 'all' ? {} : { time: filters.time }),
    ...(filters.q === '' ? {} : { q: filters.q }),
    sort: filters.sort,
  };
}

/** Request filters of the flat view, without paging. */
export function listParams(filters: AssetFilters): ListAssetsParams {
  return { ...sharedParams(filters), ...(filters.group === '' ? {} : { group: filters.group }) };
}

/** Request filters of the grouped view, without paging. */
export function groupParams(filters: AssetFilters): ListAssetGroupsParams {
  return { ...sharedParams(filters), groupBy: filters.groupBy };
}

/** The entities that still use an asset, from a 409 `asset.inUse` body; empty when the body names none. */
export function inUseEntities(error: unknown): AssetUserResponse[] {
  if (!(error instanceof ApiError) || error.status !== 409) return [];
  const usage = (error.problem as { usage?: AssetUsageEntitiesResponse } | undefined)?.usage;
  return usage?.entities ?? [];
}

export function isInUse(error: unknown): boolean {
  return error instanceof ApiError && error.status === 409 && error.problem?.code === 'asset.inUse';
}

export function isNotFound(error: unknown): boolean {
  return error instanceof ApiError && error.status === 404;
}

type Snapshot = Array<[readonly unknown[], unknown]>;

/**
 * Replaces every cached copy of an asset (lists, groups, the item) with `change(copy)`; returns the
 * cache as it was, for {@link restoreCache}.
 */
export function patchCachedItem(
  client: QueryClient,
  id: string,
  change: (item: AssetItemResponse) => AssetItemResponse,
): Snapshot {
  const previous = client.getQueriesData({ queryKey: assetKeys.root }) as Snapshot;
  const mapItems = (items: AssetItemResponse[]) =>
    items.map((item) => (item.id === id ? change(item) : item));
  for (const [key, data] of previous) {
    if (!data) continue;
    if (key[1] === 'item' && key[2] === id) {
      client.setQueryData(key, change(data as AssetItemResponse));
    } else if (key[1] === 'list') {
      const infinite = data as { pages: Array<{ items: AssetItemResponse[] }> };
      client.setQueryData(key, {
        ...infinite,
        pages: infinite.pages.map((page) => ({ ...page, items: mapItems(page.items) })),
      });
    } else if (key[1] === 'groups') {
      const infinite = data as {
        pages: Array<{ groups: Array<{ items: AssetItemResponse[] }> }>;
      };
      client.setQueryData(key, {
        ...infinite,
        pages: infinite.pages.map((page) => ({
          ...page,
          groups: page.groups.map((group) => ({ ...group, items: mapItems(group.items) })),
        })),
      });
    }
  }
  return previous;
}

/** Puts back what {@link patchCachedItem} saw. */
export function restoreCache(client: QueryClient, snapshot: Snapshot): void {
  for (const [key, data] of snapshot) client.setQueryData(key, data);
}
