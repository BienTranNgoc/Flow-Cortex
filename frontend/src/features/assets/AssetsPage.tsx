import type {
  AssetBulkBodyAction,
  AssetBulkResponse,
  AssetItemResponse,
} from '@flow-cortex/api-client';
import { UploadSimple } from '@phosphor-icons/react';
import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { PageHeading } from '../../app/PageHeading';
import { activeLocale } from '../../lib/i18n';
import { groupLabel } from './components/groupLabel';
import { AssetDialogs, type DialogRequest } from './components/AssetDialogs';
import { AssetGrid } from './components/AssetGrid';
import type { TileAction } from './components/AssetTile';
import { BulkBar } from './components/BulkBar';
import { FiltersBar } from './components/FiltersBar';
import { GroupedView } from './components/GroupedView';
import { GridFailed, GridLoading, LibraryEmpty, LibraryNoMatch } from './components/LibraryStates';
import { UploadDialog } from './components/UploadDialog';
import { UploadPanel } from './components/UploadPanel';
import { UsageMeter } from './components/UsageMeter';
import { groupParams, listParams } from './assetsApi';
import { useAssetActions, type Notice } from './hooks/useAssetActions';
import { useAssetFilters, filterSignature } from './hooks/useAssetFilters';
import { useAssetGroups } from './hooks/useAssetGroups';
import { useAssetList } from './hooks/useAssetList';
import { useBulkAssets } from './hooks/useAssetMutations';
import { useAssetTags } from './hooks/useAssetQueries';
import { useAssetSelection } from './selection';
import './assets.css';

type Reasons = Record<string, number>;

/** "2 no longer available, 1 still in use" from the skipped entries of a bulk answer. */
function skippedReasons(
  skipped: AssetBulkResponse['skipped'],
  t: ReturnType<typeof useTranslation>['t'],
): string {
  const counts = skipped.reduce<Reasons>((all, entry) => {
    all[entry.reason] = (all[entry.reason] ?? 0) + 1;
    return all;
  }, {});
  return Object.entries(counts)
    .map(([reason, count]) => {
      const label = t(`assets.bulk.reason.${reason}`, { defaultValue: reason });
      return `${count} ${label}`;
    })
    .join(', ');
}

/** `/assets`: the member's library of videos, images, audio and documents, with uploads, filters, paging, grouping and bulk actions. */
export function AssetsPage() {
  const { t } = useTranslation();
  const locale = activeLocale();
  const { filters, searchInput, setSearchInput, update, clearAll, active } = useAssetFilters();
  const grouped = filters.view === 'grouped' && filters.group === '';
  const list = useAssetList(listParams(filters), !grouped);
  const groups = useAssetGroups(groupParams(filters), grouped);
  const tags = useAssetTags();
  const bulk = useBulkAssets();
  const [notice, setNotice] = useState<Notice | null>(null);
  const [dialog, setDialog] = useState<DialogRequest | null>(null);
  const actions = useAssetActions(setNotice);
  const [uploadOpen, setUploadOpen] = useState(false);
  const uploadButtonRef = useRef<HTMLButtonElement>(null);

  // Shift-click ranges and "Select all loaded" follow the order the tiles are on screen.
  const visible: AssetItemResponse[] = grouped
    ? groups.groups.flatMap((group) => group.items)
    : list.items;
  const selection = useAssetSelection(
    visible.map((asset) => asset.id),
    filterSignature(filters),
  );

  const shown = grouped ? groups : list;
  // Nothing in the library at all: the empty state replaces the filters and the header action.
  const bare = !active && !shown.isPending && !shown.isError && visible.length === 0;
  const openUpload = () => setUploadOpen(true);

  function onAction(action: TileAction, asset: AssetItemResponse) {
    if (action === 'download') actions.download(asset);
    else setDialog({ kind: action, asset });
  }

  function runBulk(action: AssetBulkBodyAction, tag?: string) {
    setNotice(null);
    bulk.mutate(
      { ids: [...selection.selected], action, ...(tag ? { tag } : {}) },
      {
        onSuccess: (result) => {
          const done = t('assets.bulk.reportDone', { count: result.succeeded.length });
          setNotice({
            tone: result.skipped.length > 0 ? 'error' : 'ok',
            text:
              result.skipped.length > 0
                ? `${done} ${t('assets.bulk.reportSkipped', {
                    count: result.skipped.length,
                    reasons: skippedReasons(result.skipped, t),
                  })}`
                : done,
          });
          selection.clear();
        },
        onError: () => setNotice({ tone: 'error', text: t('assets.bulk.failed') }),
      },
    );
  }

  const groupName =
    filters.group === '' || grouped
      ? null
      : groupLabel(
          filters.group,
          list.items.find((asset) => asset.workflowName)?.workflowName,
          locale,
          t,
        );
  const total = list.meta?.total;
  const loadMoreLabel = t('assets.list.loadMore');
  const loadMore =
    total === undefined ? loadMoreLabel : `${loadMoreLabel} (${list.items.length} / ${total})`;

  return (
    <div className="assets-page">
      <PageHeading
        title={t('assets.page.title')}
        lede={t('assets.page.lede')}
        actions={
          bare ? undefined : (
            <button
              ref={uploadButtonRef}
              type="button"
              className="assets-button assets-button--primary"
              onClick={openUpload}
            >
              <UploadSimple aria-hidden="true" />
              {t('assets.upload.action')}
            </button>
          )
        }
      />
      <UploadPanel fallbackRef={uploadButtonRef} />
      <UsageMeter />
      {!bare && (
        <>
          <FiltersBar
            filters={filters}
            searchInput={searchInput}
            onSearch={setSearchInput}
            onChange={update}
            counts={grouped ? undefined : list.meta?.counts}
            tags={tags}
            groupName={groupName}
          />
          <BulkBar
            count={selection.count}
            capped={selection.capped}
            busy={bulk.isPending}
            onSelectAll={selection.selectAllLoaded}
            onClear={selection.clear}
            onAction={runBulk}
          />
        </>
      )}
      <div className="assets-notices">
        <output className="assets-notice">
          {notice?.tone === 'ok' ? notice.text : ''}
        </output>
        {notice?.tone === 'error' && (
          <p role="alert" className="assets-notice assets-notice--error">
            {notice.text}
          </p>
        )}
      </div>
      <section
        aria-label={t('assets.page.listLabel')}
        aria-busy={(grouped ? groups : list).isFetching}
      >
        {bare && <LibraryEmpty onUpload={openUpload} buttonRef={uploadButtonRef} />}
        {!bare && grouped && (
          <GroupedView
            query={groups}
            selected={selection.selected}
            onClearFilters={clearAll}
            onToggleSelect={selection.toggle}
            onFavorite={actions.toggleFavorite}
            onAction={onAction}
            onSeeAll={(key) => update({ view: 'flat', group: key })}
          />
        )}
        {!bare && !grouped && (
          <>
            {list.isPending && <GridLoading />}
            {list.isError && list.items.length === 0 && (
              <GridFailed onRetry={() => void list.refetch()} />
            )}
            {!list.isPending && !list.isError && list.items.length === 0 && (
              <LibraryNoMatch onClear={clearAll} />
            )}
            {list.items.length > 0 && (
              <>
                {total !== undefined && (
                  <p className="visually-hidden">{t('assets.page.total', { count: total })}</p>
                )}
                <AssetGrid
                  items={list.items}
                  selected={selection.selected}
                  label={t('assets.page.listLabel')}
                  onToggleSelect={selection.toggle}
                  onFavorite={actions.toggleFavorite}
                  onAction={onAction}
                />
                {list.isFetchNextPageError && (
                  <GridFailed onRetry={() => void list.fetchNextPage()} />
                )}
                {list.hasNextPage && !list.isFetchNextPageError && (
                  <div className="assets-more">
                    <button
                      type="button"
                      className="assets-button"
                      aria-busy={list.isFetchingNextPage || undefined}
                      disabled={list.isFetchingNextPage}
                      onClick={() => void list.fetchNextPage()}
                    >
                      {list.isFetchingNextPage
                        ? t('assets.page.loadingMore')
                        : loadMore}
                    </button>
                  </div>
                )}
              </>
            )}
          </>
        )}
      </section>
      <UploadDialog open={uploadOpen} onClose={() => setUploadOpen(false)} />
      <AssetDialogs
        request={dialog}
        onClose={() => setDialog(null)}
        onNotice={setNotice}
        onTrashed={(asset) => {
          setDialog(null);
          setNotice({ tone: 'ok', text: t('assets.status.trashed', { title: asset.title }) });
        }}
      />
    </div>
  );
}
