import { useCallback } from 'react';
import { useSearchParams } from 'react-router-dom';
import { SEARCH_MAX } from '../entitiesApi';
import { ENTITY_KINDS, type EntityKind } from '../entityRules';

export interface EntityFilters {
  kind: 'all' | EntityKind;
  q: string;
  tag: string;
  category: string;
  page: number;
}

const FILTER_KEYS = ['kind', 'q', 'tag', 'category', 'page'] as const;

function pickKind(value: string | null): 'all' | EntityKind {
  return ENTITY_KINDS.find((candidate) => candidate === value) ?? 'all';
}

function normalizeQuery(raw: string): string {
  const trimmed = raw.trim();
  return [...trimmed].slice(0, SEARCH_MAX).join('');
}

function parsePage(raw: string | null): number {
  if (!raw || !/^\d+$/.test(raw)) return 0;
  const parsed = Number.parseInt(raw, 10);
  return Number.isSafeInteger(parsed) && parsed >= 0 ? parsed : 0;
}

export function parseEntityFilters(params: URLSearchParams): EntityFilters {
  return {
    kind: pickKind(params.get('kind')),
    q: normalizeQuery(params.get('q') ?? ''),
    tag: params.get('tag')?.trim() ?? '',
    category: params.get('category')?.trim() ?? '',
    page: parsePage(params.get('page')),
  };
}

export function hasActiveEntityFilters(filters: EntityFilters): boolean {
  return (
    filters.kind !== 'all' ||
    filters.q !== '' ||
    filters.tag !== '' ||
    filters.category !== ''
  );
}

export function useEntityFilters() {
  const [params, setParams] = useSearchParams();
  const filters = parseEntityFilters(params);

  const setKind = useCallback(
    (kind: 'all' | EntityKind) => {
      setParams((current) => {
        const next = new URLSearchParams(current);
        if (kind === 'all') next.delete('kind');
        else next.set('kind', kind);
        next.delete('page');
        return next;
      });
    },
    [setParams],
  );

  const setQuery = useCallback(
    (q: string) => {
      const normalized = normalizeQuery(q);
      setParams(
        (current) => {
          const next = new URLSearchParams(current);
          if (normalized === '') next.delete('q');
          else next.set('q', normalized);
          next.delete('page');
          return next;
        },
        { replace: true },
      );
    },
    [setParams],
  );

  const setTag = useCallback(
    (tag: string) => {
      const normalized = tag.trim();
      setParams((current) => {
        const next = new URLSearchParams(current);
        if (normalized === '') next.delete('tag');
        else next.set('tag', normalized);
        next.delete('page');
        return next;
      });
    },
    [setParams],
  );

  const setCategory = useCallback(
    (category: string) => {
      const normalized = category.trim();
      setParams((current) => {
        const next = new URLSearchParams(current);
        if (normalized === '') next.delete('category');
        else next.set('category', normalized);
        next.delete('page');
        return next;
      });
    },
    [setParams],
  );

  const setPage = useCallback(
    (page: number) => {
      const normalized = Math.max(0, Math.floor(page));
      setParams((current) => {
        const next = new URLSearchParams(current);
        if (normalized === 0) next.delete('page');
        else next.set('page', String(normalized));
        return next;
      });
    },
    [setParams],
  );

  const clearFilters = useCallback(() => {
    setParams((current) => {
      const next = new URLSearchParams(current);
      for (const key of FILTER_KEYS) next.delete(key);
      return next;
    });
  }, [setParams]);

  return {
    filters,
    setKind,
    setQuery,
    setTag,
    setCategory,
    setPage,
    clearFilters,
    hasActiveFilters: hasActiveEntityFilters(filters),
  };
}
