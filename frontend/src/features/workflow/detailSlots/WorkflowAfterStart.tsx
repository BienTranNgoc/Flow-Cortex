import { useId, useState, type KeyboardEvent, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { BatchSlot } from '../../batches/BatchSlot';
import { SchedulePanel } from '../../schedules/SchedulePanel';
import { DataStorePanel } from '../dataStore/DataStorePanel';
import { WorkflowReviews } from '../reviews/WorkflowReviews';
import { WorkflowShowcase } from '../showcase/WorkflowShowcase';
import { VersionsPanel } from '../versions/VersionsPanel';
import type { WorkflowSlotProps } from './slotProps';

type DetailTabId = 'overview' | 'automation' | 'versions';

interface DetailTab {
  readonly id: DetailTabId;
  readonly labelKey: string;
}

function visibleTabs(workflow: WorkflowSlotProps['workflow']): readonly DetailTab[] {
  const tabs: DetailTab[] = [{ id: 'overview', labelKey: 'workflow.detail.tabs.overview' }];
  const hasId = Boolean(workflow.id);
  if (hasId && workflow.startInput === 'text') {
    tabs.push({ id: 'automation', labelKey: 'workflow.detail.tabs.automation' });
  }
  if (hasId) {
    tabs.push({ id: 'versions', labelKey: 'workflow.detail.tabs.versions' });
  }
  return tabs;
}

/**
 * Mount point after the start form on the workflow detail page.
 * Ad Video keeps its flat slot layout; standard workflows group secondary panels into sub-tabs.
 * A tab mounts its panels when it is first opened, so an unopened one triggers no queries, and
 * keeps them mounted, so an unsaved form survives a look at another tab.
 */
export function WorkflowAfterStart({
  workflow,
  adVideo,
  showReviews = true,
  similarSlot,
}: Readonly<WorkflowSlotProps & { showReviews?: boolean; similarSlot?: ReactNode }>) {
  const { t } = useTranslation();
  const baseId = useId();
  const [activeTab, setActiveTab] = useState<DetailTabId>('overview');
  const [visited, setVisited] = useState<ReadonlySet<DetailTabId>>(new Set(['overview']));

  if (adVideo) {
    return (
      <>
        {similarSlot}
        <WorkflowShowcase workflow={workflow} adVideo={adVideo} />
        <SchedulePanel workflow={workflow} adVideo={adVideo} />
        <BatchSlot workflow={workflow} adVideo={adVideo} />
        <DataStorePanel workflow={workflow} adVideo={adVideo} />
        <VersionsPanel workflow={workflow} adVideo={adVideo} />
        {showReviews && <WorkflowReviews workflow={workflow} />}
      </>
    );
  }

  const tabs = visibleTabs(workflow);
  const currentTab: DetailTabId = tabs.some((tab) => tab.id === activeTab)
    ? activeTab
    : 'overview';
  const panels: Record<DetailTabId, ReactNode> = {
    overview: (
      <>
        <WorkflowShowcase workflow={workflow} adVideo={false} />
        {showReviews && <WorkflowReviews workflow={workflow} />}
        {similarSlot}
      </>
    ),
    automation: (
      <>
        <SchedulePanel workflow={workflow} adVideo={false} />
        <BatchSlot workflow={workflow} adVideo={false} />
      </>
    ),
    versions: (
      <>
        <VersionsPanel workflow={workflow} adVideo={false} />
        <DataStorePanel workflow={workflow} adVideo={false} />
      </>
    ),
  };

  const openTab = (id: DetailTabId) => {
    setActiveTab(id);
    setVisited((current) => new Set(current).add(id));
  };

  const onTabKeyDown = (event: KeyboardEvent<HTMLButtonElement>, index: number) => {
    if (event.key !== 'ArrowRight' && event.key !== 'ArrowLeft') return;
    event.preventDefault();
    const step = event.key === 'ArrowRight' ? 1 : -1;
    const next = tabs[(index + step + tabs.length) % tabs.length];
    if (next) {
      openTab(next.id);
      document.getElementById(`${baseId}-tab-${next.id}`)?.focus();
    }
  };

  return (
    <section className="wf-detail-tabs" aria-label={t('workflow.detail.tabs.label')}>
      <div className="wf-detail-tablist" role="tablist">
        {tabs.map((tab, index) => {
          const selected = currentTab === tab.id;
          return (
            <button
              key={tab.id}
              id={`${baseId}-tab-${tab.id}`}
              type="button"
              role="tab"
              className="wf-detail-tab"
              aria-selected={selected}
              aria-controls={`${baseId}-panel-${tab.id}`}
              tabIndex={selected ? 0 : -1}
              onClick={() => openTab(tab.id)}
              onKeyDown={(event) => onTabKeyDown(event, index)}
            >
              {t(tab.labelKey)}
            </button>
          );
        })}
      </div>
      {tabs.map((tab) => (
        <div
          key={tab.id}
          id={`${baseId}-panel-${tab.id}`}
          role="tabpanel"
          aria-labelledby={`${baseId}-tab-${tab.id}`}
          className="wf-detail-tabpanel"
          hidden={tab.id !== currentTab}
        >
          {visited.has(tab.id) && panels[tab.id]}
        </div>
      ))}
    </section>
  );
}
