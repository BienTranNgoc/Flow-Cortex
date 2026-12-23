import type { FeaturesResponse } from '@flow-cortex/api-client';
import {
  ArrowRight,
  CaretRight,
  FolderSimple,
  Plus,
  Sparkle,
  SquaresFour,
} from '@phosphor-icons/react';
import { useId, useRef, useState, type KeyboardEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { HOME_TOOL_TABS, homeToolsForTab, type HomeToolTab } from './homeToolsCatalog';

const TAB_ICONS = {
  all: SquaresFour,
  create: Sparkle,
  workspace: FolderSimple,
} as const;

interface HomeToolsPanelProps {
  readonly features: FeaturesResponse;
  readonly showPrimaryCta?: boolean;
}

export function HomeToolsPanel({ features, showPrimaryCta = false }: HomeToolsPanelProps) {
  const { t } = useTranslation();
  const baseId = useId();
  const [activeTab, setActiveTab] = useState<HomeToolTab>('all');
  const tabRefs = useRef<Partial<Record<HomeToolTab, HTMLButtonElement | null>>>({});

  const items = homeToolsForTab(activeTab, features);

  const onTabKeyDown = (event: KeyboardEvent<HTMLButtonElement>, index: number) => {
    let nextIndex: number | null = null;
    if (event.key === 'ArrowRight') nextIndex = (index + 1) % HOME_TOOL_TABS.length;
    else if (event.key === 'ArrowLeft')
      nextIndex = (index - 1 + HOME_TOOL_TABS.length) % HOME_TOOL_TABS.length;
    else if (event.key === 'Home') nextIndex = 0;
    else if (event.key === 'End') nextIndex = HOME_TOOL_TABS.length - 1;

    if (nextIndex === null) return;
    event.preventDefault();
    const nextTab = HOME_TOOL_TABS[nextIndex];
    if (!nextTab) return;
    setActiveTab(nextTab);
    tabRefs.current[nextTab]?.focus();
  };

  return (
    <div className="home-tools" data-testid="home-tools-view">
      <div
        className="home-tools__tablist"
        role="tablist"
        aria-label={t('common.home.toolsPanel.tabsLabel')}
      >
        {HOME_TOOL_TABS.map((tab, index) => {
          const selected = activeTab === tab;
          const IconGlyph = TAB_ICONS[tab];
          return (
            <button
              key={tab}
              ref={(el) => {
                tabRefs.current[tab] = el;
              }}
              id={`${baseId}-tab-${tab}`}
              type="button"
              role="tab"
              aria-selected={selected}
              aria-controls={`${baseId}-panel`}
              tabIndex={selected ? 0 : -1}
              className={selected ? 'home-tools__tab is-active' : 'home-tools__tab'}
              onClick={() => setActiveTab(tab)}
              onKeyDown={(e) => onTabKeyDown(e, index)}
            >
              <IconGlyph size={15} aria-hidden="true" />
              <span>{t(`common.home.toolsPanel.tabs.${tab}`)}</span>
            </button>
          );
        })}
      </div>

      <div
        id={`${baseId}-panel`}
        role="tabpanel"
        aria-labelledby={`${baseId}-tab-${activeTab}`}
        className="home-tools__grid"
      >
        {items.map((item) => {
          const IconGlyph = item.icon;
          return (
            <Link key={item.id} to={item.to} className="home-tools__row">
              <span className="home-tools__icon" aria-hidden="true">
                <IconGlyph size={18} />
              </span>
              <span className="home-tools__copy">
                <span className="home-tools__title">{t(item.titleKey)}</span>
                <span className="home-tools__desc">{t(item.descKey)}</span>
              </span>
              <CaretRight
                size={15}
                weight="bold"
                className="home-tools__caret"
                aria-hidden="true"
              />
            </Link>
          );
        })}
      </div>

      <div className="home-tools__foot">
        {showPrimaryCta ? (
          <Link to="/workflows" className="cortex-btn cortex-btn--primary">
            <Plus size={16} weight="bold" aria-hidden="true" />
            {t('common.home.start')}
          </Link>
        ) : (
          <Link to="/workflows" className="home-tools__see-all">
            {t('common.home.toolsPanel.seeAll')}
            <ArrowRight size={14} weight="bold" aria-hidden="true" />
          </Link>
        )}
      </div>
    </div>
  );
}
