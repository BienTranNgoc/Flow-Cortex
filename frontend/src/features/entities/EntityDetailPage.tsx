import type { EntityRestoreResponse } from '@flow-cortex/api-client';
import { ArrowLeft, PencilSimple, Trash } from '@phosphor-icons/react';
import { useId, useRef, useState, type KeyboardEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { activeLocale } from '../../lib/i18n';
import { TrashEntityDialog } from './components/EntityDialogs';
import { EntityKindFields } from './components/EntityKindFields';
import { EntityPartMedia } from './components/EntityPartMedia';
import { EntityRunsTab } from './components/EntityRunsTab';
import { EntityVersionsTab } from './components/EntityVersionsTab';
import { formatWhen, isNotFound, problemMessageOf } from './entitiesApi';
import { draftFromEntity } from './entityRules';
import { useDeleteEntity } from './hooks/useEntityMutations';
import { useEntity, useEntityRuns } from './hooks/useEntityQueries';
import './entities.css';

type DetailTab = 'overview' | 'versions' | 'runs';
const TABS: readonly DetailTab[] = ['overview', 'versions', 'runs'];

interface Notice {
  readonly tone: 'ok' | 'error';
  readonly text: string;
}

interface DetailLocationState {
  readonly fromSearch?: string;
  readonly notice?: Notice;
}

export function EntityDetailPage() {
  const { t } = useTranslation();
  const locale = activeLocale();
  const navigate = useNavigate();
  const location = useLocation();
  const { entityId = '' } = useParams();
  const tabBaseId = useId();
  const tabRefs = useRef<Array<HTMLButtonElement | null>>([]);

  const locationState = location.state as DetailLocationState | null;
  const fromSearch =
    typeof locationState?.fromSearch === 'string' && locationState.fromSearch.startsWith('?')
      ? locationState.fromSearch
      : '';

  const entityQuery = useEntity(entityId);
  const runsQuery = useEntityRuns(entityId, 0);
  const deleteMutation = useDeleteEntity();

  const [activeTab, setActiveTab] = useState<DetailTab>('overview');
  const [notice, setNotice] = useState<Notice | null>(locationState?.notice ?? null);
  const [trashOpen, setTrashOpen] = useState(false);
  const [trashError, setTrashError] = useState<string | null>(null);
  const deletingRef = useRef(false);

  const backHref = `/entities${fromSearch}`;
  const backLink = (
    <Link to={backHref} className="action-link entities-back">
      <ArrowLeft size={16} aria-hidden="true" />
      {t('entities.detail.back')}
    </Link>
  );

  function handleTabKeyDown(event: KeyboardEvent<HTMLButtonElement>, index: number) {
    let nextIndex: number | null = null;
    if (event.key === 'ArrowRight') nextIndex = (index + 1) % TABS.length;
    else if (event.key === 'ArrowLeft') nextIndex = (index - 1 + TABS.length) % TABS.length;
    else if (event.key === 'Home') nextIndex = 0;
    else if (event.key === 'End') nextIndex = TABS.length - 1;
    if (nextIndex === null) return;
    event.preventDefault();
    const nextTab = TABS[nextIndex];
    if (!nextTab) return;
    setActiveTab(nextTab);
    tabRefs.current[nextIndex]?.focus();
  }

  function handleConfirmTrash() {
    const entity = entityQuery.data;
    if (deletingRef.current || !entity || deleteMutation.isPending) return;
    deletingRef.current = true;
    setTrashError(null);
    deleteMutation.mutate(entity.id, {
      onSuccess: () => {
        setTrashOpen(false);
        navigate(backHref, {
          state: {
            notice: { tone: 'ok', text: t('entities.status.deleted', { name: entity.name }) },
          },
        });
      },
      onError: (error) => {
        setTrashError(problemMessageOf(error) ?? t('entities.errors.deleteFailed'));
      },
      onSettled: () => {
        deletingRef.current = false;
      },
    });
  }

  function handleRestored(restored: EntityRestoreResponse) {
    setNotice({
      tone: 'ok',
      text: t('entities.status.restored', { version: restored.version }),
    });
  }

  if (entityQuery.isPending) {
    return (
      <div className="entities-page">
        {backLink}
        <BusyRegion label={t('entities.detail.loading')}>
          <Skeleton shape="card" />
        </BusyRegion>
      </div>
    );
  }

  const entity = entityQuery.data;
  if (!entity) {
    return (
      <div className="entities-page">
        {backLink}
        {isNotFound(entityQuery.error) ? (
          <>
            <PageHeading title={t('entities.detail.notFoundTitle')} />
            <StatusBlock
              kind="error"
              message={t('entities.detail.notFound')}
              action={{ label: t('entities.detail.notFoundAction'), to: '/entities' }}
            />
          </>
        ) : (
          <StatusBlock
            kind="error"
            message={t('entities.detail.failed')}
            action={{
              label: t('entities.detail.retry'),
              onClick: () => void entityQuery.refetch(),
            }}
          />
        )}
      </div>
    );
  }

  const draft = draftFromEntity(entity);
  const sortedParts = [...entity.parts].sort((a, b) => a.sort - b.sort);
  const linkedRunsCount = runsQuery.data?.total ?? 0;

  return (
    <div className="entities-page">
      {backLink}

      <div className="entities-detail__heading">
        <PageHeading
          breadcrumbs={[
            { label: t('common.nav.entities'), to: '/entities' },
            { label: entity.name },
          ]}
          title={entity.name}
          actions={
            <div className="entities-inline">
              <Link
                to={`/entities/${entity.id}/edit`}
                state={fromSearch ? { fromSearch } : undefined}
                className="entities-button entities-button--primary"
              >
                <PencilSimple size={16} aria-hidden="true" />
                {t('entities.detail.edit')}
              </Link>
              <button
                type="button"
                className="entities-button entities-button--danger"
                onClick={() => {
                  setTrashError(null);
                  setTrashOpen(true);
                }}
              >
                <Trash size={16} aria-hidden="true" />
                {t('entities.detail.delete')}
              </button>
            </div>
          }
        />

        <div className="entities-detail__meta">
          <span className={`entities-badge entities-badge--${entity.kind}`}>
            {t(`entities.kind.${entity.kind}`)}
          </span>
          <span className="entities-badge entities-badge--neutral entities-num">
            {t('entities.list.versionBadge', { version: entity.version })}
          </span>
        </div>
      </div>

      <div className="entities-notices">
        <output className="entities-notice">
          {notice?.tone === 'ok' ? notice.text : ''}
        </output>
        {notice?.tone === 'error' && (
          <p role="alert" className="entities-notice entities-notice--error">
            {notice.text}
          </p>
        )}
      </div>

      <div className="entities-tabs" role="tablist" aria-label={t('entities.detail.tabs.label')}>
        {TABS.map((tab, index) => {
          const selected = activeTab === tab;
          return (
            <button
              key={tab}
              ref={(el) => {
                tabRefs.current[index] = el;
              }}
              id={`${tabBaseId}-tab-${tab}`}
              type="button"
              role="tab"
              className="entities-tab"
              aria-selected={selected}
              aria-controls={`${tabBaseId}-panel-${tab}`}
              tabIndex={selected ? 0 : -1}
              onClick={() => setActiveTab(tab)}
              onKeyDown={(event) => handleTabKeyDown(event, index)}
            >
              {t(`entities.detail.tabs.${tab}`)}
              {tab === 'runs' && runsQuery.data && (
                <span aria-hidden="true"> ({linkedRunsCount})</span>
              )}
            </button>
          );
        })}
      </div>

      {activeTab === 'overview' && (
        <div
          id={`${tabBaseId}-panel-overview`}
          role="tabpanel"
          aria-labelledby={`${tabBaseId}-tab-overview`}
          className="entities-detail__grid"
        >
          <div className="entities-detail__content">
            <section className="entities-section">
              <h2 className="entities-section__title">
                {t('entities.detail.overview.fieldsTitle')}
              </h2>
              {entity.categoryLabel && (
                <dl className="entities-dl">
                  <div>
                    <dt>{t('entities.detail.overview.category')}</dt>
                    <dd>{entity.categoryLabel}</dd>
                  </div>
                </dl>
              )}
              <EntityKindFields kind={entity.kind} fields={draft.fields} readOnly />
              {entity.tags.length > 0 && (
                <ul className="entities-chips" aria-label={t('entities.detail.overview.tagsTitle')}>
                  {entity.tags.map((tag) => (
                    <li key={tag} className="entities-chip">
                      {tag}
                    </li>
                  ))}
                </ul>
              )}
            </section>
          </div>

          <aside className="entities-section entities-detail__aside">
            <section className="entities-section">
              <h2 className="entities-section__title">
                {t('entities.detail.overview.partsTitle')} ({sortedParts.length})
              </h2>
              {sortedParts.length === 0 ? (
                <p className="entities-field__hint">{t('entities.detail.overview.noParts')}</p>
              ) : (
                <ul className="entities-grid entities-detail__parts">
                  {sortedParts.map((part) => (
                    <li key={part.id} className="entities-card">
                      <div className="entities-card__head">
                        <span className="entities-badge entities-badge--neutral">
                          {t(`entities.roles.${part.role}`, { defaultValue: part.role })}
                        </span>
                        {part.label && <span>{part.label}</span>}
                      </div>
                      <EntityPartMedia asset={part.asset} />
                      <Link
                        to={`/assets/${part.asset.id}`}
                        className="action-link"
                        aria-label={t('entities.media.openAsset', { title: part.asset.title })}
                      >
                        {part.asset.title}
                      </Link>
                    </li>
                  ))}
                </ul>
              )}
            </section>
            <section className="entities-section entities-detail__facts">
              <h2 className="entities-section__title">{t('entities.detail.overview.metaTitle')}</h2>
              <dl className="entities-dl">
                <div>
                  <dt>{t('entities.detail.overview.kind')}</dt>
                  <dd>{t(`entities.kind.${entity.kind}`)}</dd>
                </div>
                <div>
                  <dt>{t('entities.detail.overview.handle')}</dt>
                  <dd>{t('entities.common.handle', { handle: entity.handle })}</dd>
                </div>
                <div>
                  <dt>{t('entities.detail.overview.version')}</dt>
                  <dd className="entities-num">
                    {t('entities.list.versionBadge', { version: entity.version })}
                  </dd>
                </div>
                <div>
                  <dt>{t('entities.detail.overview.created')}</dt>
                  <dd className="entities-num">
                    <time dateTime={entity.createdAt}>{formatWhen(entity.createdAt, locale)}</time>
                  </dd>
                </div>
                <div>
                  <dt>{t('entities.detail.overview.updated')}</dt>
                  <dd className="entities-num">
                    <time dateTime={entity.updatedAt}>{formatWhen(entity.updatedAt, locale)}</time>
                  </dd>
                </div>
                {runsQuery.data && (
                  <div>
                    <dt>{t('entities.detail.tabs.runs')}</dt>
                    <dd>{linkedRunsCount}</dd>
                  </div>
                )}
              </dl>
            </section>
          </aside>
        </div>
      )}

      {activeTab === 'versions' && (
        <div
          id={`${tabBaseId}-panel-versions`}
          role="tabpanel"
          aria-labelledby={`${tabBaseId}-tab-versions`}
        >
          <EntityVersionsTab
            entity={entity}
            onRestored={handleRestored}
            onReloadLatest={() => void entityQuery.refetch()}
          />
        </div>
      )}

      {activeTab === 'runs' && (
        <div
          id={`${tabBaseId}-panel-runs`}
          role="tabpanel"
          aria-labelledby={`${tabBaseId}-tab-runs`}
        >
          <EntityRunsTab entityId={entity.id} />
        </div>
      )}

      <TrashEntityDialog
        open={trashOpen}
        entityName={entity.name}
        linkedRunsCount={linkedRunsCount}
        busy={deleteMutation.isPending}
        error={trashError}
        onCancel={() => {
          setTrashOpen(false);
          setTrashError(null);
        }}
        onConfirm={handleConfirmTrash}
      />
    </div>
  );
}
