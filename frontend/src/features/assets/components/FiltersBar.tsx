import type { AssetCountsResponse, AssetTagListResponse } from '@flow-cortex/api-client';
import type { UseQueryResult } from '@tanstack/react-query';
import { Star } from '@phosphor-icons/react';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { SEARCH_MAX } from '../assetsApi';
import { GROUP_BYS, KINDS, SORTS, type AssetFilters } from '../hooks/useAssetFilters';

interface FiltersBarProps {
  readonly filters: AssetFilters;
  readonly searchInput: string;
  readonly onSearch: (value: string) => void;
  readonly onChange: (change: Partial<AssetFilters>) => void;
  /** Kind and favourite counts of the flat list; absent in the grouped view, where the API sends none. */
  readonly counts: AssetCountsResponse | undefined;
  readonly tags: UseQueryResult<AssetTagListResponse>;
  /** Name of the group the flat view is narrowed to, when it is. */
  readonly groupName: string | null;
}

const KIND_OPTIONS = ['all', ...KINDS] as const;

const SORT_KEY = {
  newest: 'sortNewest',
  oldest: 'sortOldest',
  size_desc: 'sortSizeDesc',
  size_asc: 'sortSizeAsc',
} as const;

/** Kind, source, favourite, tag, time, search, sort and view controls; every choice is written to the URL. */
export function FiltersBar({
  filters,
  searchInput,
  onSearch,
  onChange,
  counts,
  tags,
  groupName,
}: Readonly<FiltersBarProps>) {
  const { t } = useTranslation();
  const ids = useId();
  const grouped = filters.view === 'grouped' && filters.group === '';
  const noTags = tags.data?.tags.length === 0;
  let emptyTagLabel = 'assets.filters.tagAll';
  if (tags.isPending) emptyTagLabel = 'assets.filters.tagLoading';
  else if (tags.isError) emptyTagLabel = 'assets.filters.tagFailed';
  else if (noTags) emptyTagLabel = 'assets.filters.tagNone';

  function kindLabel(kind: 'all' | (typeof KINDS)[number]): string {
    const name = t(`assets.kind.${kind}`);
    return counts ? t('assets.filters.kindOption', { kind: name, count: counts[kind] }) : name;
  }

  return (
    <div className="assets-filters" role="search" aria-label={t('assets.filters.label')}>
      <div className="assets-filters__row">
        <div className="assets-field assets-field--search">
          <label className="visually-hidden" htmlFor={`${ids}-q`}>
            {t('assets.filters.searchLabel')}
          </label>
          <input
            id={`${ids}-q`}
            type="search"
            className="assets-input"
            value={searchInput}
            maxLength={SEARCH_MAX}
            placeholder={t('assets.filters.searchPlaceholder')}
            onChange={(event) => onSearch(event.target.value)}
          />
        </div>
        <fieldset className="assets-segmented assets-kind-options">
          <legend className="visually-hidden">{t('assets.filters.kindLabel')}</legend>
          {KIND_OPTIONS.map((kind) => (
            <button
              key={kind}
              type="button"
              className="assets-segmented__option"
              aria-pressed={filters.kind === kind}
              onClick={() => onChange({ kind })}
            >
              <span className="assets-num">{kindLabel(kind)}</span>
            </button>
          ))}
        </fieldset>
        <button
          type="button"
          className="assets-button assets-toggle"
          aria-pressed={filters.favorite}
          onClick={() => onChange({ favorite: !filters.favorite })}
        >
          <Star aria-hidden="true" weight={filters.favorite ? 'fill' : 'regular'} />
          <span className="assets-num">
            {counts
              ? t('assets.filters.favoriteCount', { count: counts.favorite })
              : t('assets.filters.favorite')}
          </span>
        </button>
      </div>

      <div className="assets-filters__row">
        <div className="assets-field">
          <label htmlFor={`${ids}-source`}>{t('assets.filters.sourceLabel')}</label>
          <select
            id={`${ids}-source`}
            className="assets-select"
            value={filters.source}
            onChange={(event) => onChange({ source: event.target.value as AssetFilters['source'] })}
          >
            <option value="all">{t('assets.filters.sourceAll')}</option>
            <option value="run">{t('assets.filters.sourceRun')}</option>
            <option value="upload">{t('assets.filters.sourceUpload')}</option>
            <option value="library">{t('assets.filters.sourceLibrary')}</option>
          </select>
        </div>
        <div className="assets-field">
          <label htmlFor={`${ids}-tag`}>{t('assets.filters.tagLabel')}</label>
          <select
            id={`${ids}-tag`}
            className="assets-select"
            value={filters.tag}
            aria-busy={tags.isPending || undefined}
            disabled={
              tags.isPending || tags.isError || (noTags && filters.tag === '')
            }
            onChange={(event) => onChange({ tag: event.target.value })}
          >
            <option value="">{t(emptyTagLabel)}</option>
            {tags.data?.tags.map((tag) => (
              <option key={tag.label} value={tag.label}>
                {`${tag.label} (${tag.count})`}
              </option>
            ))}
            {filters.tag !== '' && !tags.data?.tags.some((tag) => tag.label === filters.tag) && (
              <option value={filters.tag}>{filters.tag}</option>
            )}
          </select>
          {tags.isError && (
            <button
              type="button"
              className="assets-link-button"
              onClick={() => void tags.refetch()}
            >
              {t('assets.filters.tagRetry')}
            </button>
          )}
        </div>
        <div className="assets-field">
          <label htmlFor={`${ids}-time`}>{t('assets.filters.timeLabel')}</label>
          <select
            id={`${ids}-time`}
            className="assets-select"
            value={filters.time}
            onChange={(event) => onChange({ time: event.target.value as AssetFilters['time'] })}
          >
            <option value="all">{t('assets.filters.timeAll')}</option>
            <option value="7d">{t('assets.filters.time7d')}</option>
            <option value="30d">{t('assets.filters.time30d')}</option>
          </select>
        </div>
        <div className="assets-field">
          <label htmlFor={`${ids}-sort`}>{t('assets.filters.sortLabel')}</label>
          <select
            id={`${ids}-sort`}
            className="assets-select"
            value={filters.sort}
            onChange={(event) => onChange({ sort: event.target.value as AssetFilters['sort'] })}
          >
            {SORTS.map((sort) => (
              <option key={sort} value={sort}>
                {t(`assets.filters.${SORT_KEY[sort]}`)}
              </option>
            ))}
          </select>
        </div>
        <fieldset className="assets-segmented assets-view-options">
          <legend className="visually-hidden">{t('assets.filters.viewLabel')}</legend>
          <button
            type="button"
            className="assets-segmented__option"
            aria-pressed={!grouped}
            onClick={() => onChange({ view: 'flat' })}
          >
            {t('assets.filters.viewFlat')}
          </button>
          <button
            type="button"
            className="assets-segmented__option"
            aria-pressed={grouped}
            onClick={() => onChange({ view: 'grouped', group: '' })}
          >
            {t('assets.filters.viewGrouped')}
          </button>
        </fieldset>
        {grouped && (
          <div className="assets-field">
            <label htmlFor={`${ids}-groupBy`}>{t('assets.filters.groupByLabel')}</label>
            <select
              id={`${ids}-groupBy`}
              className="assets-select"
              value={filters.groupBy}
              onChange={(event) =>
                onChange({ groupBy: event.target.value as AssetFilters['groupBy'] })
              }
            >
              {GROUP_BYS.map((by) => (
                <option key={by} value={by}>
                  {t(
                    by === 'workflow'
                      ? 'assets.filters.groupByWorkflow'
                      : 'assets.filters.groupByDay',
                  )}
                </option>
              ))}
            </select>
          </div>
        )}
        {groupName !== null && (
          <p className="assets-group-chip">
            <span>{t('assets.filters.group', { name: groupName })}</span>
            <button
              type="button"
              className="assets-link-button"
              onClick={() => onChange({ group: '', view: 'grouped' })}
            >
              {t('assets.filters.groupClear')}
            </button>
          </p>
        )}
      </div>
    </div>
  );
}
