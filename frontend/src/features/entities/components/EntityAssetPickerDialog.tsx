import {
  authHeaders,
  listAssets,
  unwrap,
  type AssetItemResponse,
  type AssetPageResponse,
  type EntityPartAsset,
} from '@flow-cortex/api-client';
import { useInfiniteQuery } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import { assetKindForRole } from '../entityRules';
import { EntityDialogShell } from './EntityDialogShell';

interface EntityAssetPickerDialogProps {
  readonly open: boolean;
  readonly role: string;
  readonly selectedAssetId?: string | undefined;
  readonly onSelect: (asset: EntityPartAsset) => void;
  readonly onClose: () => void;
}

interface PickerCursor {
  cursor?: string;
  mark?: string;
}

export function EntityAssetPickerDialog({
  open,
  role,
  selectedAssetId,
  onSelect,
  onClose,
}: Readonly<EntityAssetPickerDialogProps>) {
  const { t } = useTranslation();
  const searchId = useId();
  const searchRef = useRef<HTMLInputElement>(null);
  const [search, setSearch] = useState('');
  const requiredKind = assetKindForRole(role);

  useEffect(() => {
    if (!open) setSearch('');
  }, [open]);

  const trimmed = search.trim();
  const query = useInfiniteQuery({
    queryKey: ['entities', 'asset-picker', requiredKind, trimmed],
    initialPageParam: {} as PickerCursor,
    queryFn: ({ pageParam }): Promise<AssetPageResponse> =>
      unwrap(
        listAssets(
          {
            kind: requiredKind,
            pageSize: 24,
            ...(trimmed !== '' ? { q: trimmed } : {}),
            ...(pageParam.cursor ? { cursor: pageParam.cursor } : {}),
            ...(pageParam.mark ? { mark: pageParam.mark } : {}),
          },
          authHeaders(),
        ),
      ),
    getNextPageParam: (last, pages): PickerCursor | undefined =>
      last.meta.nextCursor
        ? { cursor: last.meta.nextCursor, mark: pages[0]?.meta.mark ?? '' }
        : undefined,
    enabled: open,
  });

  function choose(item: AssetItemResponse) {
    onSelect({
      id: item.id,
      // The list is filtered to this kind, so the item has it.
      kind: requiredKind,
      title: item.title,
      mimeType: item.mimeType,
    });
    onClose();
  }

  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <EntityDialogShell
      open={open}
      title={t('entities.dialog.assetPicker.title')}
      initialFocus={searchRef}
      wide
      onCancel={onClose}
    >
      <p className="entities-field__hint">
        {requiredKind === 'audio'
          ? t('entities.dialog.assetPicker.audioFilterHint')
          : t('entities.dialog.assetPicker.imageFilterHint')}
      </p>
      <div className="entities-field">
        <label htmlFor={searchId} className="visually-hidden">
          {t('entities.dialog.assetPicker.searchLabel')}
        </label>
        <input
          ref={searchRef}
          id={searchId}
          type="search"
          className="entities-input"
          value={search}
          placeholder={t('entities.dialog.assetPicker.searchPlaceholder')}
          onChange={(event) => setSearch(event.target.value)}
        />
      </div>

      {query.isPending && (
        <BusyRegion label={t('entities.dialog.assetPicker.loading')}>
          <Skeleton shape="row" count={4} />
        </BusyRegion>
      )}

      {query.isError && !query.data && (
        <StatusBlock
          kind="error"
          message={t('entities.dialog.assetPicker.failed')}
          action={{
            label: t('entities.dialog.assetPicker.retry'),
            onClick: () => void query.refetch(),
          }}
        />
      )}

      {!query.isPending && !query.isError && items.length === 0 && (
        <StatusBlock
          kind="empty"
          message={t('entities.dialog.assetPicker.empty')}
          action={{
            label: t('entities.dialog.assetPicker.uploadAction'),
            to: '/assets',
          }}
        />
      )}

      {items.length > 0 && (
        <>
          <ul className="entities-picker__list">
            {items.map((item) => {
              const isSelected = item.id === selectedAssetId;
              return (
                <li key={item.id}>
                  <button
                    type="button"
                    className="entities-picker__item"
                    aria-pressed={isSelected}
                    onClick={() => choose(item)}
                  >
                    <span className="entities-picker__title">{item.title}</span>
                    <span className="entities-picker__meta">{item.mimeType}</span>
                    <span className="entities-badge entities-badge--neutral">
                      {isSelected
                        ? t('entities.dialog.assetPicker.selected')
                        : t('entities.dialog.assetPicker.select')}
                    </span>
                  </button>
                </li>
              );
            })}
          </ul>
          {query.isFetchNextPageError && (
            <StatusBlock
              kind="error"
              message={t('entities.dialog.assetPicker.failed')}
              action={{
                label: t('entities.dialog.assetPicker.retry'),
                onClick: () => void query.fetchNextPage(),
              }}
            />
          )}
          {query.hasNextPage && !query.isFetchNextPageError && (
            <div className="entities-pagination">
              <button
                type="button"
                className="entities-button"
                disabled={query.isFetchingNextPage}
                aria-busy={query.isFetchingNextPage || undefined}
                onClick={() => void query.fetchNextPage()}
              >
                {query.isFetchingNextPage
                  ? t('entities.dialog.assetPicker.loadingMore')
                  : t('entities.dialog.assetPicker.loadMore')}
              </button>
            </div>
          )}
        </>
      )}

      <div className="entities-dialog__actions">
        <button type="button" className="entities-button" onClick={onClose}>
          {t('entities.dialog.assetPicker.close')}
        </button>
      </div>
    </EntityDialogShell>
  );
}
