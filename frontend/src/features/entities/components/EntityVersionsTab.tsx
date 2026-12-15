import type {
  EntityChangeResponse,
  EntityDroppedPart,
  EntityResponse,
  EntityRestoreResponse,
} from '@flow-cortex/api-client';
import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import { activeLocale } from '../../../lib/i18n';
import {
  ENTITY_VERSIONS_PAGE_SIZE,
  formatWhen,
  isConflict,
  isHandleConflict,
  problemMessageOf,
} from '../entitiesApi';
import { draftFromEntity } from '../entityRules';
import { useRestoreEntityVersion } from '../hooks/useEntityMutations';
import { useEntityVersionDetail, useEntityVersions } from '../hooks/useEntityQueries';
import { EntityDialogShell } from './EntityDialogShell';
import { EntityKindFields } from './EntityKindFields';
import { EntityPagination } from './EntityPagination';
import { EntityPartMedia } from './EntityPartMedia';

interface EntityVersionsTabProps {
  readonly entity: EntityResponse;
  readonly onRestored: (restored: EntityRestoreResponse) => void;
  readonly onReloadLatest: () => void;
}

function describeChange(
  change: EntityChangeResponse,
  t: ReturnType<typeof useTranslation>['t'],
): string {
  if (change.code === 'restored') {
    return t('entities.detail.versions.changes.restored', { from: change.from ?? 0 });
  }
  if (change.code === 'tagsChanged') {
    const parts: string[] = [t('entities.detail.versions.changes.tagsChanged')];
    if (change.added && change.added.length > 0) {
      parts.push(
        t('entities.detail.versions.changes.added', { items: change.added.join(', ') }),
      );
    }
    if (change.removed && change.removed.length > 0) {
      parts.push(
        t('entities.detail.versions.changes.removed', { items: change.removed.join(', ') }),
      );
    }
    return parts.join(' — ');
  }
  return t(`entities.detail.versions.changes.${change.code}`);
}

export function EntityVersionsTab({
  entity,
  onRestored,
  onReloadLatest,
}: Readonly<EntityVersionsTabProps>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const [page, setPage] = useState(0);
  const [selectedVersion, setSelectedVersion] = useState<number | null>(null);
  const [restoreTarget, setRestoreTarget] = useState<number | null>(null);
  const [restoreError, setRestoreError] = useState<{
    kind: 'versionConflict' | 'handleConflict' | 'error';
    text: string;
  } | null>(null);
  const [droppedParts, setDroppedParts] = useState<EntityDroppedPart[]>([]);
  const cancelRestoreRef = useRef<HTMLButtonElement>(null);
  const restoringRef = useRef(false);

  const versionsQuery = useEntityVersions(entity.id, page);
  const snapshotQuery = useEntityVersionDetail(
    entity.id,
    selectedVersion,
    selectedVersion !== null,
  );
  const restoreMutation = useRestoreEntityVersion();

  function openRestore(version: number) {
    setRestoreError(null);
    setRestoreTarget(version);
  }

  function confirmRestore() {
    if (restoringRef.current || restoreTarget === null || restoreMutation.isPending) return;
    restoringRef.current = true;
    setRestoreError(null);
    const target = restoreTarget;
    restoreMutation.mutate(
      { id: entity.id, version: target, baseVersion: entity.version },
      {
        onSuccess: (restored) => {
          setRestoreTarget(null);
          setSelectedVersion(null);
          setDroppedParts(restored.droppedParts);
          onRestored(restored);
        },
        onError: (error) => {
          if (isConflict(error)) {
            if (isHandleConflict(error)) {
              setRestoreError({
                kind: 'handleConflict',
                text: problemMessageOf(error) ?? t('entities.errors.handleTaken'),
              });
            } else {
              setRestoreError({
                kind: 'versionConflict',
                text: problemMessageOf(error) ?? t('entities.errors.conflict'),
              });
            }
          } else {
            setRestoreError({
              kind: 'error',
              text: problemMessageOf(error) ?? t('entities.errors.restoreFailed'),
            });
          }
        },
        onSettled: () => {
          restoringRef.current = false;
        },
      },
    );
  }

  if (versionsQuery.isPending) {
    return (
      <BusyRegion label={t('entities.detail.versions.loading')}>
        <Skeleton shape="row" count={4} />
      </BusyRegion>
    );
  }

  if (versionsQuery.isError && !versionsQuery.data) {
    return (
      <StatusBlock
        kind="error"
        message={t('entities.detail.versions.failed')}
        action={{
          label: t('entities.detail.versions.retry'),
          onClick: () => void versionsQuery.refetch(),
        }}
      />
    );
  }

  const versions = versionsQuery.data?.items ?? [];
  const total = versionsQuery.data?.total ?? 0;

  if (versions.length === 0) {
    return <StatusBlock kind="empty" message={t('entities.detail.versions.empty')} />;
  }

  const snapshotEntity = snapshotQuery.data?.entity;
  const snapshotDraft = snapshotEntity ? draftFromEntity(snapshotEntity) : null;

  return (
    <div className="entities-page">
      {droppedParts.length > 0 && (
        <div className="entities-alert entities-alert--warning" role="status">
          <div>
            <p className="entities-field__label">
              {t('entities.detail.versions.droppedParts.title')}
            </p>
            <p className="entities-alert__text">
              {t('entities.detail.versions.droppedParts.message', {
                count: droppedParts.length,
              })}
            </p>
            <ul className="entities-version-row__changes">
              {droppedParts.map((part, idx) => (
                <li key={`${part.assetId}-${idx}`}>
                  {t('entities.detail.versions.droppedPartItem', {
                    role: t(`entities.roles.${part.role}`, { defaultValue: part.role }),
                    label: part.label || part.assetId,
                  })}
                </li>
              ))}
            </ul>
          </div>
          <button
            type="button"
            className="entities-button entities-button--sm"
            onClick={() => setDroppedParts([])}
          >
            {t('entities.detail.versions.droppedParts.dismiss')}
          </button>
        </div>
      )}

      {selectedVersion !== null && (
        <section className="entities-section">
          <div className="entities-snapshot-banner" role="status">
            <span>
              {t('entities.detail.versions.viewingBanner', { version: selectedVersion })}
            </span>
            <div className="entities-version-row__actions">
              <button
                type="button"
                className="entities-button entities-button--sm"
                onClick={() => setSelectedVersion(null)}
              >
                {t('entities.detail.versions.backToCurrent')}
              </button>
              {snapshotQuery.data && !snapshotQuery.data.current && (
                <button
                  type="button"
                  className="entities-button entities-button--primary entities-button--sm"
                  onClick={() => openRestore(selectedVersion)}
                >
                  {t('entities.detail.versions.restoreThis')}
                </button>
              )}
            </div>
          </div>

          {snapshotQuery.isPending && (
            <BusyRegion label={t('entities.detail.versions.snapshotLoading')}>
              <Skeleton shape="card" />
            </BusyRegion>
          )}

          {snapshotQuery.isError && !snapshotEntity && (
            <StatusBlock
              kind="error"
              message={t('entities.detail.versions.snapshotFailed')}
              action={{
                label: t('entities.detail.versions.retry'),
                onClick: () => void snapshotQuery.refetch(),
              }}
            />
          )}

          {snapshotEntity && snapshotDraft && (
            <div className="entities-page">
              <dl className="entities-dl">
                <div>
                  <dt>{t('entities.form.nameLabel')}</dt>
                  <dd>{snapshotEntity.name}</dd>
                </div>
                <div>
                  <dt>{t('entities.detail.overview.handle')}</dt>
                  <dd>{t('entities.common.handle', { handle: snapshotEntity.handle })}</dd>
                </div>
                <div>
                  <dt>{t('entities.detail.overview.category')}</dt>
                  <dd>
                    {snapshotEntity.categoryLabel ?? t('entities.detail.overview.noCategory')}
                  </dd>
                </div>
                <div>
                  <dt>{t('entities.detail.overview.tagsTitle')}</dt>
                  <dd>
                    {snapshotEntity.tags.length > 0 ? (
                      <ul className="entities-chips">
                        {snapshotEntity.tags.map((tag) => (
                          <li key={tag} className="entities-chip">
                            {tag}
                          </li>
                        ))}
                      </ul>
                    ) : (
                      t('entities.detail.overview.noTags')
                    )}
                  </dd>
                </div>
              </dl>

              <EntityKindFields
                kind={snapshotEntity.kind}
                fields={snapshotDraft.fields}
                readOnly
              />

              {snapshotEntity.parts.length > 0 && (
                <ul className="entities-grid">
                  {[...snapshotEntity.parts]
                    .sort((a, b) => a.sort - b.sort)
                    .map((part) => (
                      <li key={part.id} className="entities-card">
                        <span className="entities-badge entities-badge--neutral">
                          {t(`entities.roles.${part.role}`, { defaultValue: part.role })}
                        </span>
                        {part.label && <span>{part.label}</span>}
                        <EntityPartMedia asset={part.asset} compact />
                      </li>
                    ))}
                </ul>
              )}
            </div>
          )}
        </section>
      )}

      <ul className="entities-versions__list">
        {versions.map((ver) => (
          <li
            key={ver.version}
            className={
              selectedVersion === ver.version
                ? 'entities-version-row entities-version-row--selected'
                : 'entities-version-row'
            }
          >
            <div className="entities-version-row__info">
              <div className="entities-version-row__head">
                <span className="entities-badge entities-badge--neutral entities-num">
                  {t('entities.detail.versions.versionLabel', { version: ver.version })}
                </span>
                {ver.current && (
                  <span className="entities-badge entities-badge--current">
                    {t('entities.detail.versions.currentBadge')}
                  </span>
                )}
                <time dateTime={ver.createdAt} className="entities-card__meta entities-num">
                  {formatWhen(ver.createdAt, locale)}
                </time>
                {ver.usedInRuns > 0 && (
                  <span className="entities-badge entities-badge--neutral entities-num">
                    {t('entities.detail.versions.usedInRuns', { count: ver.usedInRuns })}
                  </span>
                )}
              </div>

              {ver.changes.length > 0 && (
                <ul className="entities-version-row__changes">
                  {ver.changes.map((change, idx) => (
                    <li key={`${ver.version}-${change.code}-${idx}`}>
                      {describeChange(change, t)}
                    </li>
                  ))}
                </ul>
              )}
            </div>

            <div className="entities-version-row__actions">
              <button
                type="button"
                className="entities-button entities-button--sm"
                onClick={() => setSelectedVersion(ver.version)}
              >
                {t('entities.detail.versions.viewSnapshot')}
              </button>
              {!ver.current && (
                <button
                  type="button"
                  className="entities-button entities-button--primary entities-button--sm"
                  onClick={() => openRestore(ver.version)}
                >
                  {t('entities.detail.versions.restore')}
                </button>
              )}
            </div>
          </li>
        ))}
      </ul>

      <EntityPagination
        page={page}
        pageSize={ENTITY_VERSIONS_PAGE_SIZE}
        total={total}
        onPageChange={setPage}
      />

      <EntityDialogShell
        open={restoreTarget !== null}
        title={t('entities.dialog.restore.title', { version: restoreTarget ?? 0 })}
        initialFocus={cancelRestoreRef}
        busy={restoreMutation.isPending}
        onCancel={() => {
          setRestoreTarget(null);
          setRestoreError(null);
        }}
      >
        <p className="entities-dialog__text">
          {t('entities.dialog.restore.messageWithLive', {
            live: entity.version,
            version: restoreTarget ?? 0,
          })}
        </p>

        {restoreError && (
          <div className="entities-alert" role="alert">
            <p className="entities-alert__text">{restoreError.text}</p>
            {restoreError.kind === 'versionConflict' && (
              <button
                type="button"
                className="entities-button entities-button--sm"
                onClick={() => {
                  setRestoreTarget(null);
                  setRestoreError(null);
                  onReloadLatest();
                }}
              >
                {t('entities.form.conflictReload')}
              </button>
            )}
            {restoreError.kind === 'error' && (
              <button
                type="button"
                className="entities-button entities-button--sm"
                onClick={confirmRestore}
              >
                {t('entities.detail.versions.retry')}
              </button>
            )}
          </div>
        )}

        <div className="entities-dialog__actions">
          <button
            ref={cancelRestoreRef}
            type="button"
            className="entities-button"
            disabled={restoreMutation.isPending}
            onClick={() => {
              setRestoreTarget(null);
              setRestoreError(null);
            }}
          >
            {t('entities.dialog.cancel')}
          </button>
          <button
            type="button"
            className="entities-button entities-button--primary"
            disabled={restoreMutation.isPending}
            aria-busy={restoreMutation.isPending || undefined}
            onClick={confirmRestore}
          >
            {restoreMutation.isPending
              ? t('entities.dialog.restore.busy')
              : t('entities.dialog.restore.confirm')}
          </button>
        </div>
      </EntityDialogShell>
    </div>
  );
}
