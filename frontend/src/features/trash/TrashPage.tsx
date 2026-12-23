import type { TrashItem } from '@flow-cortex/api-client';
import { ConfirmDialog } from '@flow-cortex/ui-kit';
import { ArrowCounterClockwise } from '@phosphor-icons/react/dist/csr/ArrowCounterClockwise';
import { MagnifyingGlass } from '@phosphor-icons/react/dist/csr/MagnifyingGlass';
import { Trash } from '@phosphor-icons/react/dist/csr/Trash';
import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../app/BusyRegion';
import { PageContainer } from '../../app/layout/PageContainer';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { problemDetailOf } from '../../lib/problemMessage';
import {
  useEmptyTrashMutation,
  usePurgeTrashMutation,
  useRestoreTrashMutation,
  useTrashListQuery,
} from './useTrash';
import './TrashPage.css';

const KNOWN_TYPE_KEYS: Record<string, string> = {
  asset: 'common.trash.types.asset',
  entity: 'common.trash.types.entity',
  workflow: 'common.trash.types.workflow',
  drive_item: 'common.trash.types.drive_item',
};

type ConfirmTarget =
  | { readonly kind: 'purge'; readonly item: TrashItem }
  | { readonly kind: 'empty' };

function formatDate(iso: string, locale: ReturnType<typeof activeLocale>): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return new Intl.DateTimeFormat(locale === 'vi' ? 'vi-VN' : 'en-US', {
    dateStyle: 'medium',
    timeStyle: 'short',
  }).format(date);
}

/** `/trash` — list, filter, restore or permanently remove recently deleted items. */
export function TrashPage() {
  const { t } = useTranslation();
  const locale = activeLocale();
  const [selectedType, setSelectedType] = useState<string>('all');
  const [search, setSearch] = useState('');
  const [confirm, setConfirm] = useState<ConfirmTarget | null>(null);
  const [feedback, setFeedback] = useState<{ tone: 'ok' | 'error'; text: string } | null>(null);

  const query = useTrashListQuery({
    ...(selectedType !== 'all' ? { type: selectedType } : {}),
    ...(search.trim() ? { q: search.trim() } : {}),
    size: 50,
  });
  const restore = useRestoreTrashMutation();
  const purge = usePurgeTrashMutation();
  const empty = useEmptyTrashMutation();

  const items = query.data?.items ?? [];
  const counts = useMemo(() => query.data?.counts ?? {}, [query.data?.counts]);
  const totalCount = useMemo(
    () => Object.values(counts).reduce((sum, n) => sum + n, 0),
    [counts],
  );

  const typeTabs = useMemo(() => {
    const keys = Object.keys(counts).filter((k) => (counts[k] ?? 0) > 0 || k === selectedType);
    return ['all', ...keys];
  }, [counts, selectedType]);

  const typeLabel = (type: string) =>
    type === 'all'
      ? t('common.trash.types.all')
      : KNOWN_TYPE_KEYS[type]
        ? t(KNOWN_TYPE_KEYS[type])
        : type;

  const busy = restore.isPending || purge.isPending || empty.isPending;

  const handleRestore = (item: TrashItem) => {
    setFeedback(null);
    restore.mutate([{ type: item.type, id: item.id }], {
      onSuccess: (res) => {
        if (res.skipped.length > 0) {
          setFeedback({ tone: 'error', text: t('common.trash.errors.restoreSkipped') });
        } else {
          setFeedback({ tone: 'ok', text: t('common.trash.status.restored', { name: item.name }) });
        }
      },
      onError: (err) => {
        setFeedback({ tone: 'error', text: problemDetailOf(err) ?? t('common.trash.errors.restoreFailed') });
      },
    });
  };

  const handleConfirm = () => {
    if (!confirm) return;
    setFeedback(null);
    if (confirm.kind === 'purge') {
      const target = confirm.item;
      purge.mutate([{ type: target.type, id: target.id }], {
        onSuccess: () => {
          setConfirm(null);
          setFeedback({ tone: 'ok', text: t('common.trash.status.purged', { name: target.name }) });
        },
        onError: (err) => {
          setConfirm(null);
          setFeedback({ tone: 'error', text: problemDetailOf(err) ?? t('common.trash.errors.purgeFailed') });
        },
      });
    } else {
      empty.mutate(undefined, {
        onSuccess: () => {
          setConfirm(null);
          setFeedback({ tone: 'ok', text: t('common.trash.status.emptied') });
        },
        onError: (err) => {
          setConfirm(null);
          setFeedback({ tone: 'error', text: problemDetailOf(err) ?? t('common.trash.errors.emptyFailed') });
        },
      });
    }
  };

  return (
    <PageContainer variant="directory" className="trash-page">
      <PageHeading
        title={t('common.trash.title')}
        lede={t('common.trash.lede')}
        actions={
          items.length > 0 && (
            <button
              type="button"
              className="cortex-btn cortex-btn--danger"
              disabled={busy}
              onClick={() => setConfirm({ kind: 'empty' })}
            >
              <Trash size={16} aria-hidden="true" />
              {t('common.trash.actions.empty')}
            </button>
          )
        }
      />

      {feedback && (
        <div
          role={feedback.tone === 'error' ? 'alert' : 'status'}
          className={
            feedback.tone === 'error'
              ? 'trash-page__notice trash-page__notice--error'
              : 'trash-page__notice trash-page__notice--ok'
          }
        >
          {feedback.text}
        </div>
      )}

      <div className="page-toolbar page-toolbar--surface trash-page__toolbar">
        <label className="trash-page__search" aria-label={t('common.trash.searchLabel')}>
          <MagnifyingGlass size={16} aria-hidden="true" />
          <input
            type="search"
            placeholder={t('common.trash.searchPlaceholder')}
            value={search}
            onChange={(event) => setSearch(event.target.value)}
          />
        </label>

        {typeTabs.length > 1 && (
          <div className="trash-page__tabs" role="group" aria-label={t('common.trash.filterLabel')}>
            {typeTabs.map((tab) => {
              const count = tab === 'all' ? totalCount : (counts[tab] ?? 0);
              const active = selectedType === tab;
              return (
                <button
                  key={tab}
                  type="button"
                  aria-pressed={active}
                  className={active ? 'trash-page__tab is-active' : 'trash-page__tab'}
                  onClick={() => setSelectedType(tab)}
                >
                  <span>{typeLabel(tab)}</span>
                  <span className="trash-page__tab-count">{formatNumber(count, locale)}</span>
                </button>
              );
            })}
          </div>
        )}
      </div>

      {query.isLoading && (
        <BusyRegion label={t('common.trash.loading')}>
          <Skeleton shape="row" count={4} />
        </BusyRegion>
      )}

      {query.isError && !query.data && (
        <StatusBlock
          kind="error"
          message={problemDetailOf(query.error) ?? t('common.trash.errors.loadFailed')}
          action={{ label: t('common.state.retry'), onClick: () => void query.refetch() }}
        />
      )}

      {!query.isLoading && !query.isError && items.length === 0 && (
        <StatusBlock
          kind="empty"
          message={
            search.trim() || selectedType !== 'all'
              ? t('common.state.noMatch')
              : t('common.trash.empty')
          }
          action={
            search.trim() || selectedType !== 'all'
              ? {
                  label: t('common.state.clearFilters'),
                  onClick: () => {
                    setSearch('');
                    setSelectedType('all');
                  },
                }
              : undefined
          }
        />
      )}

      {items.length > 0 && (
        <ul className="trash-page__list">
          {items.map((item) => (
            <li key={`${item.type}:${item.id}`} className="trash-page__row">
              <div className="trash-page__info">
                <div className="trash-page__head">
                  <span className="trash-page__name">{item.name}</span>
                  <span className="trash-page__type">{typeLabel(item.type)}</span>
                </div>
                <p className="trash-page__meta">
                  {t('common.trash.meta', {
                    deletedAt: formatDate(item.deletedAt, locale),
                    days: formatNumber(item.remainingDays, locale),
                  })}
                </p>
              </div>
              <div className="trash-page__actions">
                <button
                  type="button"
                  className="cortex-btn cortex-btn--secondary"
                  disabled={busy}
                  onClick={() => handleRestore(item)}
                >
                  <ArrowCounterClockwise size={15} aria-hidden="true" />
                  {t('common.trash.actions.restore')}
                </button>
                <button
                  type="button"
                  className="cortex-btn cortex-btn--danger"
                  disabled={busy}
                  onClick={() => setConfirm({ kind: 'purge', item })}
                >
                  <Trash size={15} aria-hidden="true" />
                  {t('common.trash.actions.purge')}
                </button>
              </div>
            </li>
          ))}
        </ul>
      )}

      <ConfirmDialog
        open={confirm !== null}
        tone="danger"
        busy={purge.isPending || empty.isPending}
        title={
          confirm?.kind === 'purge'
            ? t('common.trash.confirm.purgeTitle')
            : t('common.trash.confirm.emptyTitle')
        }
        description={
          confirm?.kind === 'purge'
            ? t('common.trash.confirm.purgeDesc', { name: confirm.item.name })
            : t('common.trash.confirm.emptyDesc')
        }
        confirmLabel={
          confirm?.kind === 'purge'
            ? t('common.trash.actions.purge')
            : t('common.trash.actions.empty')
        }
        cancelLabel={t('common.trash.actions.cancel')}
        onConfirm={handleConfirm}
        onCancel={() => {
          if (!purge.isPending && !empty.isPending) setConfirm(null);
        }}
      />
    </PageContainer>
  );
}
