import type { AssetItemResponse } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../../lib/i18n';
import type { useAssetGroups } from '../hooks/useAssetGroups';
import { AssetGrid } from './AssetGrid';
import type { TileAction } from './AssetTile';
import { groupLabel } from './groupLabel';
import { GridFailed, GridLoading, LibraryEmpty } from './LibraryStates';

interface GroupedViewProps {
  readonly query: ReturnType<typeof useAssetGroups>;
  readonly selected: ReadonlySet<string>;
  readonly filtered: boolean;
  readonly onClearFilters: () => void;
  readonly onToggleSelect: (id: string, range: boolean) => void;
  readonly onFavorite: (asset: AssetItemResponse) => void;
  readonly onAction: (action: TileAction, asset: AssetItemResponse) => void;
  /** Opens the flat view narrowed to one group. */
  readonly onSeeAll: (key: string) => void;
}

/** Groups of assets (by workflow or day): a header with the title, count and "See all", and the first tiles. */
export function GroupedView({
  query,
  selected,
  filtered,
  onClearFilters,
  onToggleSelect,
  onFavorite,
  onAction,
  onSeeAll,
}: Readonly<GroupedViewProps>) {
  const { t } = useTranslation();
  const locale = activeLocale();

  if (query.isPending) return <GridLoading />;
  if (query.isError && query.groups.length === 0)
    return <GridFailed onRetry={() => void query.refetch()} />;
  if (query.groups.length === 0)
    return <LibraryEmpty filtered={filtered} onClear={onClearFilters} />;

  return (
    <div aria-busy={query.isFetching && !query.isFetchingNextPage}>
      <ul className="assets-groups" aria-label={t('assets.groups.listLabel')}>
        {query.groups.map((group) => {
          const title = groupLabel(group.key, group.title, locale, t);
          return (
            <li key={group.key} className="assets-group">
              <div className="assets-group__head">
                <h2 className="assets-group__title">{title}</h2>
                <span className="assets-group__count assets-num">
                  {t('assets.groups.count', { count: group.count })}
                </span>
                <button
                  type="button"
                  className="assets-button"
                  aria-label={t('assets.groups.seeAllFor', { title })}
                  onClick={() => onSeeAll(group.key)}
                >
                  {t('assets.groups.seeAll')}
                </button>
              </div>
              <AssetGrid
                items={group.items}
                selected={selected}
                label={title}
                onToggleSelect={onToggleSelect}
                onFavorite={onFavorite}
                onAction={onAction}
              />
            </li>
          );
        })}
      </ul>
      {query.isFetchNextPageError && <GridFailed onRetry={() => void query.fetchNextPage()} />}
      {query.hasNextPage && !query.isFetchNextPageError && (
        <div className="assets-more">
          <button
            type="button"
            className="assets-button"
            aria-busy={query.isFetchingNextPage || undefined}
            disabled={query.isFetchingNextPage}
            onClick={() => void query.fetchNextPage()}
          >
            {query.isFetchingNextPage ? t('assets.page.loadingMore') : t('assets.groups.loadMore')}
          </button>
        </div>
      )}
    </div>
  );
}
