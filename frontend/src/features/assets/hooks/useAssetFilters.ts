import { useCallback, useEffect, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { SEARCH_MAX } from '../assetsApi';

export const KINDS = ['video', 'image', 'audio', 'document'] as const;
export const SOURCES = ['run', 'upload', 'library'] as const;
export const TIMES = ['7d', '30d'] as const;
export const SORTS = ['newest', 'oldest', 'size_desc', 'size_asc'] as const;
export const GROUP_BYS = ['workflow', 'day'] as const;

export interface AssetFilters {
  kind: 'all' | (typeof KINDS)[number];
  source: 'all' | (typeof SOURCES)[number];
  tag: string;
  favorite: boolean;
  time: 'all' | (typeof TIMES)[number];
  q: string;
  sort: (typeof SORTS)[number];
  view: 'flat' | 'grouped';
  groupBy: (typeof GROUP_BYS)[number];
  /** A group key (`workflow:<id>`, `upload`, `day:<date>`) the flat view is narrowed to. */
  group: string;
}

/** Search typed into the box is written to the URL after this pause. */
export const SEARCH_DEBOUNCE_MS = 300;

/** The keys {@link clearAll} removes: the narrowing filters, not the way the library is shown. */
const FILTER_KEYS = ['kind', 'source', 'tag', 'favorite', 'time', 'q', 'group'] as const;

function pick<T extends string>(value: string | null, allowed: readonly T[]): T | undefined {
  return allowed.find((candidate) => candidate === value);
}

/** Search text as sent: trimmed and cut to 200 characters. */
export function normalizeSearch(raw: string): string {
  return raw.trim().slice(0, SEARCH_MAX);
}

/** Reads the filters out of a URL query; a value that is not one of the allowed ones means its default. */
export function parseFilters(params: URLSearchParams): AssetFilters {
  return {
    kind: pick(params.get('kind'), KINDS) ?? 'all',
    source: pick(params.get('source'), SOURCES) ?? 'all',
    tag: params.get('tag')?.trim() ?? '',
    favorite: params.get('favorite') === 'true',
    time: pick(params.get('time'), TIMES) ?? 'all',
    q: normalizeSearch(params.get('q') ?? ''),
    sort: pick(params.get('sort'), SORTS) ?? 'newest',
    view: params.get('view') === 'grouped' ? 'grouped' : 'flat',
    groupBy: pick(params.get('groupBy'), GROUP_BYS) ?? 'workflow',
    group: params.get('group')?.trim() ?? '',
  };
}

const DEFAULTS: AssetFilters = parseFilters(new URLSearchParams());

export function hasActiveFilters(filters: AssetFilters): boolean {
  return (
    filters.kind !== 'all' ||
    filters.source !== 'all' ||
    filters.tag !== '' ||
    filters.favorite ||
    filters.time !== 'all' ||
    filters.q !== '' ||
    filters.group !== ''
  );
}

/** One string that changes whenever the narrowing filters do; the selection resets on it. */
export function filterSignature(filters: AssetFilters): string {
  return JSON.stringify([
    filters.kind,
    filters.source,
    filters.tag,
    filters.favorite,
    filters.time,
    filters.q,
    filters.group,
    filters.view,
    filters.groupBy,
  ]);
}

function writeValue(params: URLSearchParams, key: keyof AssetFilters, value: string | boolean) {
  const text = String(value);
  if (text === String(DEFAULTS[key]) || text === '') params.delete(key);
  else params.set(key, text);
}

/**
 * The library's filters, kept in the URL query so a reload and back/forward restore them. Choices
 * push a history entry; typing writes `q` (trimmed, at most 200 characters) after a pause and
 * replaces the entry.
 */
export function useAssetFilters() {
  const [params, setParams] = useSearchParams();
  const filters = parseFilters(params);
  const [searchInput, setSearchInput] = useState(filters.q);
  // The last `q` this hook wrote or saw, so only an outside change (back, clear) rewrites the box.
  const knownQ = useRef(filters.q);

  useEffect(() => {
    if (filters.q === knownQ.current) return;
    knownQ.current = filters.q;
    setSearchInput(filters.q);
  }, [filters.q]);

  useEffect(() => {
    const wanted = normalizeSearch(searchInput);
    if (wanted === knownQ.current) return undefined;
    const timer = setTimeout(() => {
      knownQ.current = wanted;
      setParams(
        (current) => {
          const next = new URLSearchParams(current);
          writeValue(next, 'q', wanted);
          return next;
        },
        { replace: true },
      );
    }, SEARCH_DEBOUNCE_MS);
    return () => clearTimeout(timer);
  }, [searchInput, setParams]);

  const update = useCallback(
    (change: Partial<AssetFilters>) => {
      setParams((current) => {
        const next = new URLSearchParams(current);
        for (const [key, value] of Object.entries(change) as Array<
          [keyof AssetFilters, string | boolean]
        >) {
          writeValue(next, key, value);
        }
        return next;
      });
    },
    [setParams],
  );

  const clearAll = useCallback(() => {
    knownQ.current = '';
    setSearchInput('');
    setParams((current) => {
      const next = new URLSearchParams(current);
      for (const key of FILTER_KEYS) next.delete(key);
      return next;
    });
  }, [setParams]);

  return {
    filters,
    searchInput,
    setSearchInput: (value: string) => setSearchInput(value.slice(0, SEARCH_MAX)),
    update,
    clearAll,
    active: hasActiveFilters(filters),
  };
}
