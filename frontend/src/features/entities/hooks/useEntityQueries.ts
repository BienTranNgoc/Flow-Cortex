import {
  authHeaders,
  getEntity,
  getEntityVersion,
  listEntities,
  listEntityCategories,
  listEntityLabels,
  listEntityRuns,
  listEntityTags,
  listEntityVersions,
  unwrap,
} from '@flow-cortex/api-client';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import {
  ENTITY_RUNS_PAGE_SIZE,
  ENTITY_VERSIONS_PAGE_SIZE,
  entityKeys,
  listEntitiesParams,
} from '../entitiesApi';
import type { EntityFilters } from './useEntityFilters';

export function useEntityList(filters: EntityFilters) {
  const params = listEntitiesParams(filters);
  return useQuery({
    queryKey: entityKeys.list(params),
    queryFn: () => unwrap(listEntities(params, authHeaders())),
    placeholderData: keepPreviousData,
  });
}

export function useEntity(id: string) {
  return useQuery({
    queryKey: entityKeys.item(id),
    queryFn: () => unwrap(getEntity(id, authHeaders())),
    enabled: id !== '',
  });
}

export function useEntityVersions(id: string, page = 0) {
  return useQuery({
    queryKey: entityKeys.versions(id, page),
    queryFn: () =>
      unwrap(listEntityVersions(id, { page, size: ENTITY_VERSIONS_PAGE_SIZE }, authHeaders())),
    enabled: id !== '',
    placeholderData: keepPreviousData,
  });
}

export function useEntityVersionDetail(id: string, version: number | null, enabled = true) {
  const targetVersion = version ?? 0;
  return useQuery({
    queryKey: entityKeys.versionDetail(id, targetVersion),
    queryFn: () => unwrap(getEntityVersion(id, targetVersion, authHeaders())),
    enabled: enabled && id !== '' && version !== null && version > 0,
  });
}

export function useEntityRuns(id: string, page = 0) {
  return useQuery({
    queryKey: entityKeys.runs(id, page),
    queryFn: () =>
      unwrap(listEntityRuns(id, { page, size: ENTITY_RUNS_PAGE_SIZE }, authHeaders())),
    enabled: id !== '',
    placeholderData: keepPreviousData,
  });
}

export function useEntityTags(q = '') {
  const trimmed = q.trim();
  return useQuery({
    queryKey: entityKeys.tags(trimmed),
    queryFn: () => unwrap(listEntityTags(trimmed ? { q: trimmed } : undefined, authHeaders())),
  });
}

export function useEntityCategories(q = '') {
  const trimmed = q.trim();
  return useQuery({
    queryKey: entityKeys.categories(trimmed),
    queryFn: () =>
      unwrap(listEntityCategories(trimmed ? { q: trimmed } : undefined, authHeaders())),
  });
}

export function useEntityLabels(role: string, q = '') {
  const trimmed = q.trim();
  return useQuery({
    queryKey: entityKeys.labels(role, trimmed),
    queryFn: () =>
      unwrap(
        listEntityLabels(
          { ...(role ? { role } : {}), ...(trimmed ? { q: trimmed } : {}) },
          authHeaders(),
        ),
      ),
    enabled: role !== '',
  });
}
