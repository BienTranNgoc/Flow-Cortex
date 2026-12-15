import { ApiError, type ListEntitiesParams } from '@flow-cortex/api-client';
import type { Locale } from '@flow-cortex/i18n';
import type { QueryClient } from '@tanstack/react-query';
import { formatDateTime } from '../../lib/format';
import type { EntityFilters } from './hooks/useEntityFilters';

export const ENTITY_PAGE_SIZE = 20;
export const ENTITY_VERSIONS_PAGE_SIZE = 20;
export const ENTITY_RUNS_PAGE_SIZE = 20;

export const NAME_MAX = 200;
export const HANDLE_MIN = 2;
export const HANDLE_MAX = 48;
export const FIELD_TEXT_MAX = 4000;
export const FIELD_LIST_MAX = 20;
export const FIELDS_SERIALIZED_MAX = 32768;
export const PARTS_MAX = 20;
export const LABEL_MAX = 60;
export const TAGS_MAX = 20;
export const TAG_MAX = 40;
export const CATEGORY_MAX = 40;
export const SEARCH_MAX = 100;

export const entityKeys = {
  root: ['entities'] as const,
  list: (params: ListEntitiesParams) => ['entities', 'list', params] as const,
  item: (id: string) => ['entities', 'item', id] as const,
  versions: (id: string, page: number) => ['entities', 'versions', id, page] as const,
  versionDetail: (id: string, version: number) =>
    ['entities', 'version-detail', id, version] as const,
  runs: (id: string, page: number) => ['entities', 'runs', id, page] as const,
  tags: (q: string) => ['entities', 'tags', q] as const,
  categories: (q: string) => ['entities', 'categories', q] as const,
  labels: (role: string, q: string) => ['entities', 'labels', role, q] as const,
};

export function invalidateEntities(client: QueryClient): Promise<void> {
  return client.invalidateQueries({ queryKey: entityKeys.root });
}

export function invalidateEntity(client: QueryClient, id: string): Promise<void> {
  return client.invalidateQueries({
    queryKey: entityKeys.root,
    predicate: (query) => {
      const section = query.queryKey[1];
      if (
        section === 'list' ||
        section === 'tags' ||
        section === 'categories' ||
        section === 'labels'
      ) {
        return true;
      }
      return query.queryKey[2] === id;
    },
  });
}

export function listEntitiesParams(filters: EntityFilters): ListEntitiesParams {
  return {
    page: filters.page,
    size: ENTITY_PAGE_SIZE,
    ...(filters.kind === 'all' ? {} : { kind: filters.kind }),
    ...(filters.q === '' ? {} : { q: filters.q }),
    ...(filters.tag === '' ? {} : { tag: filters.tag }),
    ...(filters.category === '' ? {} : { category: filters.category }),
  };
}

export function isNotFound(error: unknown): boolean {
  return error instanceof ApiError && error.status === 404;
}

export function isConflict(error: unknown): boolean {
  return error instanceof ApiError && error.status === 409;
}

export function isHandleConflict(
  error: unknown,
  serverFields?: Record<string, string>,
): boolean {
  if (serverFields && 'handle' in serverFields) return true;
  if (!(error instanceof ApiError) || error.status !== 409) return false;
  const code = error.problem?.code?.normalize('NFC').toLowerCase() ?? '';
  const detail = error.problem?.detail?.normalize('NFC').toLowerCase() ?? '';
  return (
    code.includes('handle') ||
    detail.includes('handle') ||
    code.includes('định danh') ||
    detail.includes('định danh')
  );
}

export function fieldErrorsOf(error: unknown): Record<string, string> {
  if (!(error instanceof ApiError) || !error.problem?.errors) return {};
  const result: Record<string, string> = {};
  for (const [key, value] of Object.entries(error.problem.errors)) {
    if (typeof value === 'string') result[key] = value;
  }
  return result;
}

export function problemMessageOf(error: unknown): string | null {
  if (!(error instanceof ApiError)) return null;
  const detail = error.problem?.detail?.trim();
  if (detail) return detail;
  const title = error.problem?.title?.trim();
  return title || null;
}

export function formatWhen(value: string, locale: Locale): string {
  return formatDateTime(value, locale, { dateStyle: 'medium', timeStyle: 'short' });
}
