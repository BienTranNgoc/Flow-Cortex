import type { EntityKindCounts } from '@flow-cortex/api-client';
import { useEffect, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { SEARCH_MAX } from '../entitiesApi';
import { ENTITY_KINDS, type EntityKind } from '../entityRules';
import type { EntityFilters } from '../hooks/useEntityFilters';
import { useEntityCategories, useEntityTags } from '../hooks/useEntityQueries';

interface EntityFiltersBarProps {
  readonly filters: EntityFilters;
  readonly counts?: EntityKindCounts | undefined;
  readonly result?: { shown: number; total: number } | undefined;
  readonly hasActiveFilters: boolean;
  readonly onKindChange: (kind: 'all' | EntityKind) => void;
  readonly onQueryChange: (q: string) => void;
  readonly onTagChange: (tag: string) => void;
  readonly onCategoryChange: (category: string) => void;
  readonly onClear: () => void;
}

const KIND_TABS: readonly ('all' | EntityKind)[] = ['all', ...ENTITY_KINDS];

function countForKind(
  counts: EntityKindCounts | undefined,
  kind: 'all' | EntityKind,
): number | undefined {
  if (!counts) return undefined;
  if (kind === 'all') {
    return counts.brand + counts.product + counts.character + counts.voice;
  }
  return counts[kind];
}

export function EntityFiltersBar({
  filters,
  counts,
  result,
  hasActiveFilters,
  onKindChange,
  onQueryChange,
  onTagChange,
  onCategoryChange,
  onClear,
}: Readonly<EntityFiltersBarProps>) {
  const { t } = useTranslation();
  const searchId = useId();
  const tagId = useId();
  const categoryId = useId();
  const [searchInput, setSearchInput] = useState(filters.q);

  useEffect(() => {
    setSearchInput((current) => (current.trim() === filters.q ? current : filters.q));
  }, [filters.q]);

  const tagsQuery = useEntityTags();
  const categoriesQuery = useEntityCategories();

  const tagOptions = (tagsQuery.data?.items ?? []).map((item) => item.tag);
  if (filters.tag && !tagOptions.includes(filters.tag)) {
    tagOptions.unshift(filters.tag);
  }

  const categoryOptions = (categoriesQuery.data?.items ?? []).map((item) => item.label);
  if (filters.category && !categoryOptions.includes(filters.category)) {
    categoryOptions.unshift(filters.category);
  }

  return (
    <div className="entities-filters" role="search" aria-label={t('entities.filters.label')}>
      <div className="entities-filters__primary">
        <fieldset className="entities-kind-tabs">
          <legend className="visually-hidden">{t('entities.filters.kindLabel')}</legend>
          {KIND_TABS.map((kind) => {
            const count = countForKind(counts, kind);
            const kindLabel = t(`entities.kind.${kind}`);
            const label =
              count !== undefined
                ? t('entities.filters.kindOption', { kind: kindLabel, count })
                : kindLabel;
            return (
              <button
                key={kind}
                type="button"
                className="entities-kind-tab entities-num"
                aria-pressed={filters.kind === kind}
                onClick={() => onKindChange(kind)}
              >
                {label}
              </button>
            );
          })}
        </fieldset>

        <div className="entities-filter-field entities-filter-field--search">
          <label className="visually-hidden" htmlFor={searchId}>
            {t('entities.filters.searchLabel')}
          </label>
          <input
            id={searchId}
            type="search"
            className="entities-input"
            value={searchInput}
            maxLength={SEARCH_MAX}
            placeholder={t('entities.filters.searchPlaceholder')}
            onChange={(event) => {
              const value = event.target.value;
              setSearchInput(value);
              onQueryChange(value);
            }}
          />
        </div>
      </div>

      <div className="entities-toolbar">
        <div className="entities-filter-field">
          <label htmlFor={tagId}>{t('entities.filters.tagLabel')}</label>
          <select
            id={tagId}
            className="entities-select"
            value={filters.tag}
            onChange={(event) => onTagChange(event.target.value)}
          >
            <option value="">{t('entities.filters.tagAll')}</option>
            {tagOptions.map((tag) => (
              <option key={tag} value={tag}>
                {tag}
              </option>
            ))}
          </select>
        </div>

        <div className="entities-filter-field">
          <label htmlFor={categoryId}>{t('entities.filters.categoryLabel')}</label>
          <select
            id={categoryId}
            className="entities-select"
            value={filters.category}
            onChange={(event) => onCategoryChange(event.target.value)}
          >
            <option value="">{t('entities.filters.categoryAll')}</option>
            {categoryOptions.map((category) => (
              <option key={category} value={category}>
                {category}
              </option>
            ))}
          </select>
        </div>

        {hasActiveFilters && (
          <button
            type="button"
            className="entities-button entities-button--ghost"
            onClick={onClear}
          >
            {t('entities.filters.clear')}
          </button>
        )}
        {result && (
          <p className="entities-total entities-num">{t('entities.filters.results', result)}</p>
        )}
      </div>
    </div>
  );
}
