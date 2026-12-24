import { useId, useRef, useState, type KeyboardEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { useFeaturesQuery } from '../../app/useFeatures';
import { FilesPanel } from './FilesPanel';
import { HistoryPanel } from './HistoryPanel';
import './assets.css';

const TABS = ['files', 'history'] as const;
type LibraryTab = (typeof TABS)[number];

/** `/assets`: the library. Files, and, while the results feature is on, the history of run results. */
export function AssetsPage() {
  const { t } = useTranslation();
  const ids = useId();
  const [params, setParams] = useSearchParams();
  const features = useFeaturesQuery();
  const tabbed = features.data?.drive === true;
  const requested: LibraryTab = params.get('tab') === 'history' ? 'history' : 'files';
  // A link to the history waits for the switches, rather than listing files it is about to replace.
  const waiting = requested === 'history' && features.isPending;
  const tab: LibraryTab = tabbed ? requested : 'files';
  const tabRefs = useRef<Partial<Record<LibraryTab, HTMLButtonElement | null>>>({});
  const [actionsSlot, setActionsSlot] = useState<HTMLDivElement | null>(null);

  function select(next: LibraryTab) {
    setParams(
      (current) => {
        const updated = new URLSearchParams(current);
        if (next === 'files') updated.delete('tab');
        else updated.set('tab', next);
        return updated;
      },
      { replace: true },
    );
  }

  function onKeyDown(event: KeyboardEvent<HTMLButtonElement>) {
    const index = TABS.indexOf(tab);
    const moves: Record<string, number> = {
      ArrowRight: (index + 1) % TABS.length,
      ArrowLeft: (index - 1 + TABS.length) % TABS.length,
      Home: 0,
      End: TABS.length - 1,
    };
    const target = moves[event.key];
    if (target === undefined) return;
    event.preventDefault();
    const next = TABS[target] as LibraryTab;
    select(next);
    tabRefs.current[next]?.focus();
  }

  function renderPanel() {
    if (waiting) {
      return (
        <BusyRegion label={t('assets.page.loading')}>
          <Skeleton shape="card" />
        </BusyRegion>
      );
    }
    return tab === 'history' ? <HistoryPanel /> : <FilesPanel actionsSlot={actionsSlot} />;
  }

  return (
    <div className="assets-page">
      <PageHeading
        title={t('assets.page.title')}
        lede={t('assets.page.lede')}
        actions={tab === 'files' && !waiting ? <div ref={setActionsSlot} /> : undefined}
      />
      {tabbed && (
        <div role="tablist" aria-label={t('assets.tabs.label')} className="assets-tabs">
          {TABS.map((candidate) => (
            <button
              key={candidate}
              ref={(element) => {
                tabRefs.current[candidate] = element;
              }}
              type="button"
              role="tab"
              id={`${ids}-tab-${candidate}`}
              aria-selected={candidate === tab}
              aria-controls={candidate === tab ? `${ids}-panel` : undefined}
              tabIndex={candidate === tab ? 0 : -1}
              className="assets-tab"
              onClick={() => select(candidate)}
              onKeyDown={onKeyDown}
            >
              {t(`assets.tabs.${candidate}`)}
            </button>
          ))}
        </div>
      )}
      <div
        id={`${ids}-panel`}
        role={tabbed ? 'tabpanel' : undefined}
        aria-labelledby={tabbed ? `${ids}-tab-${tab}` : undefined}
        className="assets-panel"
      >
        {renderPanel()}
      </div>
    </div>
  );
}
