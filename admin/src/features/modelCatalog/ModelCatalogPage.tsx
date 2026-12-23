import type { CatalogCapabilityList } from '@flow-cortex/api-client';
import { useId, useRef, useState, type KeyboardEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { Pager } from '../../app/AdminList';
import { EmptyState } from '../../app/EmptyState';
import { PageHeading } from '../../app/PageHeading';
import { StatusPill } from '../../app/StatusPill';
import { TableRegion } from '../../app/TableRegion';
import { usePageTitle } from '../../app/usePageTitle';
import { CapabilityStatePill, ResolutionPill } from './CatalogPills';
import { ChatChainView } from './ChatChainView';
import { DescriptorsView } from './DescriptorsView';
import { useCapabilities } from './useModelCatalog';
import './modelCatalog.css';

type TabId = 'capabilities' | 'descriptors' | 'chatChain';
const TABS: readonly TabId[] = ['capabilities', 'descriptors', 'chatChain'];
const PAGE_SIZE = 10;

/** The server's `uncatalogued` list: registered engine types that have no catalog row yet. */
function UncataloguedNotice({ keys }: Readonly<{ keys: readonly string[] }>) {
  const { t } = useTranslation();
  if (keys.length === 0) return null;
  return (
    <output className="cortex-admin-disabled-banner">
      <strong>{t('modelCatalog.capabilities.uncatalogued.title', { count: keys.length })}</strong>{' '}
      {t('modelCatalog.capabilities.uncatalogued.body')} <code>{keys.join(', ')}</code>
    </output>
  );
}

function CapabilitiesTab({
  list,
  isPending,
  isError,
  onRetry,
}: Readonly<{
  list: CatalogCapabilityList | undefined;
  isPending: boolean;
  isError: boolean;
  onRetry: () => void;
}>) {
  const { t } = useTranslation();
  const [page, setPage] = useState(0);
  const allRows = list?.capabilities ?? [];
  const totalPages = Math.max(1, Math.ceil(allRows.length / PAGE_SIZE));
  const safePage = Math.min(page, totalPages - 1);
  const visibleRows = allRows.slice(safePage * PAGE_SIZE, (safePage + 1) * PAGE_SIZE);
  const columns = {
    capability: t('modelCatalog.capabilities.columns.capability'),
    category: t('modelCatalog.capabilities.columns.category'),
    group: t('modelCatalog.capabilities.columns.group'),
    state: t('modelCatalog.capabilities.columns.state'),
    resolution: t('modelCatalog.capabilities.columns.resolution'),
    models: t('modelCatalog.capabilities.columns.models'),
    engine: t('modelCatalog.capabilities.columns.engine'),
  };

  return (
    <section className="model-catalog-tab" aria-label={t('modelCatalog.tabs.capabilities')}>
      {isError && (
        <div className="cortex-admin-error">
          <p role="alert">{t('modelCatalog.loadError')}</p>
          <button type="button" className="cortex-admin-btn" onClick={onRetry}>
            {t('modelCatalog.retry')}
          </button>
        </div>
      )}
      {isPending && <output className="cortex-admin-loading">{t('modelCatalog.loading')}</output>}
      {list && <UncataloguedNotice keys={list.uncatalogued} />}
      {list?.capabilities.length === 0 && (
        <EmptyState
          title={t('modelCatalog.capabilities.empty')}
          description={t('modelCatalog.capabilities.emptyHint')}
        />
      )}
      {list && list.capabilities.length > 0 && (
        <TableRegion label={t('modelCatalog.capabilities.tableLabel')}>
          <table className="cortex-admin-table model-catalog-table">
            <thead>
              <tr>
                <th scope="col">{columns.capability}</th>
                <th scope="col" className="model-catalog-col-extra">
                  {columns.category}
                </th>
                <th scope="col" className="model-catalog-col-extra">
                  {columns.group}
                </th>
                <th scope="col">{columns.state}</th>
                <th scope="col">{columns.resolution}</th>
                <th scope="col">{columns.models}</th>
                <th scope="col" className="model-catalog-col-extra">
                  {columns.engine}
                </th>
              </tr>
            </thead>
            <tbody>
              {visibleRows.map((row) => (
                <tr key={row.capability}>
                  <td data-label={columns.capability}>
                    <Link
                      className="cortex-admin-link"
                      to={`/model-catalog/${encodeURIComponent(row.capability)}`}
                    >
                      <code>{row.capability}</code>
                    </Link>
                  </td>
                  <td data-label={columns.category} className="model-catalog-col-extra">
                    {t(`modelCatalog.categories.${row.category}`, { defaultValue: row.category })}
                  </td>
                  <td data-label={columns.group} className="model-catalog-col-extra">
                    {t(`modelCatalog.groups.${row.uiGroup}`, { defaultValue: row.uiGroup })}
                  </td>
                  <td data-label={columns.state}>
                    <CapabilityStatePill enabled={row.enabled} />
                  </td>
                  <td data-label={columns.resolution}>
                    <ResolutionPill
                      status={row.resolution.status}
                      modelKey={row.resolution.modelKey}
                    />
                  </td>
                  <td data-label={columns.models}>
                    {t('modelCatalog.capabilities.modelsValue', {
                      total: row.modelCount,
                      enabled: row.enabledModelCount,
                    })}
                  </td>
                  <td data-label={columns.engine} className="model-catalog-col-extra">
                    <StatusPill
                      tone={row.registered ? 'success' : 'warning'}
                      label={t(
                        row.registered
                          ? 'modelCatalog.capabilities.registered'
                          : 'modelCatalog.capabilities.notRegistered',
                      )}
                    />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </TableRegion>
      )}
      {allRows.length > 0 && (
        <Pager
          page={safePage}
          size={PAGE_SIZE}
          total={allRows.length}
          nounKey="modelCatalog.capabilities.noun"
          onPageChange={setPage}
        />
      )}
    </section>
  );
}

/** `/model-catalog`: the capability catalog and the shipped model descriptors. */
export function ModelCatalogPage() {
  const { t } = useTranslation();
  usePageTitle(t('modelCatalog.title'));
  const [active, setActive] = useState<TabId>('capabilities');
  const baseId = useId();
  const tabRefs = useRef<Partial<Record<TabId, HTMLButtonElement | null>>>({});
  const capabilities = useCapabilities();

  const onKeyDown = (event: KeyboardEvent<HTMLButtonElement>, index: number) => {
    const step = { ArrowRight: 1, ArrowLeft: -1 }[event.key];
    let target: number | undefined;
    if (event.key === 'Home') {
      target = 0;
    } else if (event.key === 'End') {
      target = TABS.length - 1;
    } else if (step !== undefined) {
      target = (index + step + TABS.length) % TABS.length;
    }
    if (target === undefined) return;
    event.preventDefault();
    const next = TABS[target]!;
    setActive(next);
    const nextTab = tabRefs.current[next];
    nextTab?.focus();
    nextTab?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
  };

  return (
    <div className="model-catalog-page">
      <PageHeading
        eyebrow={t('modelCatalog.eyebrow')}
        title={t('modelCatalog.title')}
        description={t('modelCatalog.description')}
      />
      <div className="model-catalog-tabs" role="tablist" aria-label={t('modelCatalog.tabs.label')}>
        {TABS.map((tab, index) => (
          <button
            key={tab}
            ref={(node) => {
              tabRefs.current[tab] = node;
            }}
            type="button"
            role="tab"
            id={`${baseId}-tab-${tab}`}
            aria-selected={active === tab}
            aria-controls={active === tab ? `${baseId}-panel-${tab}` : undefined}
            tabIndex={active === tab ? 0 : -1}
            className="model-catalog-tab-button"
            onClick={() => setActive(tab)}
            onKeyDown={(event) => onKeyDown(event, index)}
          >
            {t(`modelCatalog.tabs.${tab}`)}
          </button>
        ))}
      </div>
      <div
        role="tabpanel"
        id={`${baseId}-panel-${active}`}
        aria-labelledby={`${baseId}-tab-${active}`}
        className="model-catalog-panel"
      >
        {active === 'capabilities' && (
          <CapabilitiesTab
            list={capabilities.data}
            isPending={capabilities.isPending}
            isError={capabilities.isError}
            onRetry={() => capabilities.refetch()}
          />
        )}
        {active === 'descriptors' && <DescriptorsView />}
        {active === 'chatChain' && <ChatChainView />}
      </div>
    </div>
  );
}
