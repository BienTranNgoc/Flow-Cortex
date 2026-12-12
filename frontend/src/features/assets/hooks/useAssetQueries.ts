import {
  authHeaders,
  getAsset,
  getAssetUsage,
  getAssetViewUrl,
  listAssetTags,
  unwrap,
} from '@flow-cortex/api-client';
import { useQuery } from '@tanstack/react-query';
import { assetKeys } from '../assetsApi';

/** Storage use of the space: total and per kind. */
export function useAssetUsage() {
  return useQuery({
    queryKey: assetKeys.usage,
    queryFn: () => unwrap(getAssetUsage(authHeaders())),
  });
}

/** Tags in use, for the tag filter. */
export function useAssetTags() {
  return useQuery({
    queryKey: assetKeys.tags,
    queryFn: () => unwrap(listAssetTags(authHeaders())),
  });
}

/** One asset; a 404 (unknown or malformed id) is an answer the page shows as "not found". */
export function useAsset(id: string) {
  return useQuery({
    queryKey: assetKeys.item(id),
    queryFn: () => unwrap(getAsset(id, authHeaders())),
    enabled: id !== '',
  });
}

/**
 * The signed link that shows an asset inline. Links expire, so none is kept: it is read when the
 * detail opens and read again when the player reports an error (see the viewer).
 */
export function useAssetViewUrl(id: string, enabled: boolean) {
  return useQuery({
    queryKey: assetKeys.viewUrl(id),
    queryFn: () => unwrap(getAssetViewUrl(id, authHeaders())),
    enabled: enabled && id !== '',
    gcTime: 0,
    staleTime: 0,
    refetchOnWindowFocus: false,
  });
}
