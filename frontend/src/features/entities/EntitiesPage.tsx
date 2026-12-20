import type { EntityResponse } from '@flow-cortex/api-client';
import { Plus } from '@phosphor-icons/react';
import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useLocation } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { EntityCard } from './components/EntityCard';
import { TrashEntityDialog } from './components/EntityDialogs';
import { EntityFiltersBar } from './components/EntityFiltersBar';
import { EntityPagination } from './components/EntityPagination';
import { ENTITY_PAGE_SIZE, problemMessageOf } from './entitiesApi';
import { useEntityFilters } from './hooks/useEntityFilters';
import { useDeleteEntity } from './hooks/useEntityMutations';
import { useEntityList, useEntityRuns } from './hooks/useEntityQueries';
import './entities.css';

interface Notice {
  readonly tone: 'ok' | 'error';
  readonly text: string;
}

interface EntitiesLocationState {
  readonly notice?: Notice;
}

export function EntitiesPage() {
  const { t } = useTranslation();
  const location = useLocation();
  const initialNotice = (location.state as EntitiesLocationState | null)?.notice ?? null;
  const {
    filters,
    setKind,
    setQuery,
    setTag,
    setCategory,
    setPage,
    clearFilters,
    hasActiveFilters,
  } = useEntityFilters();
  const listQuery = useEntityList(filters);
  const deleteMutation = useDeleteEntity();

  const [notice, setNotice] = useState<Notice | null>(initialNotice);
  const [trashTarget, setTrashTarget] = useState<EntityResponse | null>(null);
  const [trashError, setTrashError] = useState<string | null>(null);
  const deletingRef = useRef(false);
  const trashRunsQuery = useEntityRuns(trashTarget?.id ?? '', 0);

  const data = listQuery.data;
  const items = data?.items ?? [];
  const counts = data?.counts;
  const totalAcrossKinds = counts
    ? counts.brand + counts.product + counts.character + counts.voice
    : 0;

  function openTrash(entity: EntityResponse) {
    setTrashError(null);
    setTrashTarget(entity);
  }

  function confirmTrash() {
    if (deletingRef.current || !trashTarget || deleteMutation.isPending) return;
    deletingRef.current = true;
    setTrashError(null);
    const target = trashTarget;
    deleteMutation.mutate(target.id, {
      onSuccess: () => {
        setTrashTarget(null);
        setNotice({ tone: 'ok', text: t('entities.status.deleted', { name: target.name }) });
      },
      onError: (error) => {
        setTrashError(problemMessageOf(error) ?? t('entities.errors.deleteFailed'));
      },
      onSettled: () => {
        deletingRef.current = false;
      },
    });
  }

  return (
    <div className="entities-page">
      <PageHeading
        title={t('entities.page.title')}
        lede={t('entities.page.lede')}
        actions={
          <Link to="/entities/new" className="entities-button entities-button--primary">
            <Plus size={16} aria-hidden="true" />
            {t('entities.page.createAction')}
          </Link>
        }
      />

      <EntityFiltersBar
        filters={filters}
        counts={counts}
        result={data ? { shown: items.length, total: data.total } : undefined}
        hasActiveFilters={hasActiveFilters}
        onKindChange={setKind}
        onQueryChange={setQuery}
        onTagChange={setTag}
        onCategoryChange={setCategory}
        onClear={clearFilters}
      />

      <div className="entities-notices">
        <p role="status" className="entities-notice">
          {notice?.tone === 'ok' ? notice.text : ''}
        </p>
        {notice?.tone === 'error' && (
          <p role="alert" className="entities-notice entities-notice--error">
            {notice.text}
          </p>
        )}
      </div>

      <section aria-label={t('entities.page.listLabel')} aria-busy={listQuery.isFetching}>
        {listQuery.isPending && (
          <BusyRegion label={t('entities.page.loading')}>
            <div className="entities-grid">
              <Skeleton shape="card" count={6} />
            </div>
          </BusyRegion>
        )}

        {listQuery.isError && !data && (
          <StatusBlock
            kind="error"
            message={t('entities.page.failed')}
            action={{
              label: t('entities.page.retry'),
              onClick: () => void listQuery.refetch(),
            }}
          />
        )}

        {!listQuery.isPending &&
          !listQuery.isError &&
          items.length === 0 &&
          (!hasActiveFilters && totalAcrossKinds === 0 ? (
            <StatusBlock
              kind="empty"
              message={t('entities.list.emptyTitle')}
              action={{
                label: t('entities.list.emptyAction'),
                to: '/entities/new',
              }}
            />
          ) : (
            <div aria-live="polite">
              <StatusBlock
                kind="empty"
                message={t('entities.list.noMatch')}
                action={{
                  label: t('entities.list.noMatchAction'),
                  onClick: clearFilters,
                }}
              />
            </div>
          ))}

        {items.length > 0 && data && (
          <>
            <ul className="entities-grid">
              {items.map((entity) => (
                <EntityCard
                  key={entity.id}
                  entity={entity}
                  fromSearch={location.search}
                  onTrash={openTrash}
                />
              ))}
            </ul>
            <div className="entities-list-footer">
              <p className="entities-total entities-num">
                {t('entities.page.total', { count: data.total })}
              </p>
              <EntityPagination
                page={filters.page}
                pageSize={ENTITY_PAGE_SIZE}
                total={data.total}
                onPageChange={setPage}
              />
            </div>
          </>
        )}
      </section>

      <TrashEntityDialog
        open={trashTarget !== null}
        entityName={trashTarget?.name ?? ''}
        linkedRunsCount={trashRunsQuery.isPlaceholderData ? 0 : (trashRunsQuery.data?.total ?? 0)}
        busy={deleteMutation.isPending}
        error={trashError}
        onCancel={() => {
          setTrashTarget(null);
          setTrashError(null);
        }}
        onConfirm={confirmTrash}
      />
    </div>
  );
}
