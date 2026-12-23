import { MagnifyingGlass } from '@phosphor-icons/react';
import {
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ChangeEvent,
  type KeyboardEvent,
} from 'react';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router-dom';
import type { Item, MarketplaceItem } from '@flow-cortex/api-client';
import { PageContainer } from '../../app/layout/PageContainer';
import { PageHeading } from '../../app/PageHeading';
import { StatusBlock } from '../../app/StatusBlock';
import { isDemoWorkflow } from '../dashboard/workflowMeta';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { useShowcases } from '../workflow/showcase/useShowcase';
import {
  EXPLORE_SORTS,
  MAX_SEARCH_LENGTH,
  hasFilters,
  isCanonical,
  limitTerms,
  parse,
  serialize,
  type ExploreSort,
  type ExploreState,
  type ExploreTab,
} from './exploreSearchParams';
import { MarketplaceCard } from './MarketplaceCard';
import { PagedCards, type CardsViewMode } from './PagedCards';
import { stepTypeLabelKey } from './stepTypeLabels';
import {
  useMarketplaceBrowse,
  useMarketplaceFacets,
  useMarketplaceStats,
  useRecommended,
  useSavedWorkflows,
  useWorkflowCounts,
} from './useMarketplace';
import './ExplorePage.css';
import './MarketplaceGrid.css';

const SEARCH_DEBOUNCE_MS = 300;
const EXPLORE_VIEW_KEY = 'nodi.explore.viewMode';
const TABS: readonly ExploreTab[] = ['discover', 'saved'];

function readExploreViewMode(): CardsViewMode {
  try {
    return window.localStorage.getItem(EXPLORE_VIEW_KEY) === 'list' ? 'list' : 'grid';
  } catch {
    return 'grid';
  }
}

function saveExploreViewMode(mode: CardsViewMode): void {
  try {
    window.localStorage.setItem(EXPLORE_VIEW_KEY, mode);
  } catch {
    // Ignore storage errors.
  }
}

type Update = (patch: Partial<ExploreState>, replace?: boolean) => void;

const itemKey = (item: MarketplaceItem) => item.workflow.id ?? item.workflow.name ?? '';
const savedKey = (item: Item) => item.workflow.id ?? item.bookmarkedAt;
const isListed = (item: Item | MarketplaceItem) => !isDemoWorkflow(item.workflow.name);

function SearchField({
  value,
  onCommit,
}: Readonly<{ value: string; onCommit: (q: string) => void }>) {
  const { t } = useTranslation();
  const [draft, setDraft] = useState(value);
  const commit = useRef(onCommit);
  commit.current = onCommit;

  // A change the member did not type (clear filters, back) replaces the draft; their own typing,
  // spaces included, is left alone.
  useEffect(() => {
    setDraft((typed) => (typed.trim() === value ? typed : value));
  }, [value]);

  useEffect(() => {
    if (draft.trim() === value) return undefined;
    const timer = setTimeout(() => commit.current(draft.trim()), SEARCH_DEBOUNCE_MS);
    return () => clearTimeout(timer);
  }, [draft, value]);

  return (
    <label className="mp-toolbar__search">
      <MagnifyingGlass size={16} aria-hidden="true" />
      <span className="visually-hidden">{t('workflow.marketplace.search.label')}</span>
      <input
        type="search"
        value={draft}
        maxLength={MAX_SEARCH_LENGTH}
        placeholder={t('workflow.marketplace.search.placeholder')}
        onChange={(event: ChangeEvent<HTMLInputElement>) =>
          setDraft(limitTerms(event.target.value))
        }
      />
    </label>
  );
}

const HIDDEN_EXPLORE_STEP_TYPES: ReadonlySet<string> = new Set(['echo', 'fail']);

function StepTypeChips({ state, update }: Readonly<{ state: ExploreState; update: Update }>) {
  const { t } = useTranslation();
  const facets = useMarketplaceFacets();
  const chips = useMemo(() => {
    const listed = (facets.data?.stepTypes ?? []).filter(
      ({ type }) => Boolean(stepTypeLabelKey(type)) && !HIDDEN_EXPLORE_STEP_TYPES.has(type),
    );
    const missing = state.types
      .filter(
        (type) =>
          Boolean(stepTypeLabelKey(type)) &&
          !HIDDEN_EXPLORE_STEP_TYPES.has(type) &&
          !listed.some((facet) => facet.type === type),
      )
      .map((type) => ({ type, count: undefined as number | undefined }));
    return [...listed.map(({ type, count }) => ({ type, count })), ...missing];
  }, [facets.data, state.types]);

  if (chips.length === 0) return null;
  const toggle = (type: string) =>
    update({
      types: state.types.includes(type)
        ? state.types.filter((chosen) => chosen !== type)
        : [...state.types, type],
    });

  return (
    <fieldset className="mp-chips">
      <legend className="visually-hidden">{t('workflow.marketplace.filters.legend')}</legend>
      {chips.map(({ type, count }) => {
        const key = stepTypeLabelKey(type);
        const label = key ? t(key) : type;
        const pressed = state.types.includes(type);
        return (
          <button
            key={type}
            type="button"
            className={`mp-chip${pressed ? ' is-pressed' : ''}`}
            aria-pressed={pressed}
            onClick={() => toggle(type)}
          >
            {count === undefined
              ? label
              : t('workflow.marketplace.filters.chip', {
                  label,
                  count: formatNumber(count, activeLocale()),
                })}
          </button>
        );
      })}
    </fieldset>
  );
}

function Row({
  id,
  title,
  items,
  onSeeAll,
}: Readonly<{ id: string; title: string; items: MarketplaceItem[]; onSeeAll?: () => void }>) {
  const { t } = useTranslation();
  const visible = items.filter(isListed);
  const showcases = useShowcases(visible.map((item) => item.workflow.id));
  if (visible.length === 0) return null;
  return (
    <section className="mp-section" aria-labelledby={id}>
      <div className="mp-section__head">
        <h2 id={id} className="mp-section__title">
          {title}
        </h2>
        {onSeeAll && (
          <button
            type="button"
            className="mp-section__link"
            aria-label={t('workflow.marketplace.rows.seeAllNamed', { row: title })}
            onClick={onSeeAll}
          >
            {t('workflow.marketplace.rows.seeAll')}
          </button>
        )}
      </div>
      <ul className="mp-grid">
        {visible.map((item) => (
          <li key={itemKey(item)}>
            <MarketplaceCard item={item} showcase={showcases.get(item.workflow.id ?? '')} />
          </li>
        ))}
      </ul>
    </section>
  );
}

function DiscoverPanel({
  state,
  update,
  viewMode,
  onViewModeChange,
}: Readonly<{
  state: ExploreState;
  update: Update;
  viewMode: CardsViewMode;
  onViewModeChange: (mode: CardsViewMode) => void;
}>) {
  const { t } = useTranslation();
  const filtered = hasFilters(state);
  const results = useMarketplaceBrowse({ q: state.q, types: state.types, sort: state.sort });
  const recommended = useRecommended(3, !filtered);
  const showcases = useShowcases(
    (results.data?.items ?? []).filter(isListed).map((item) => item.workflow.id),
  );

  const choose = (sort: ExploreSort) => update({ sort, sortChosen: true });
  const clearFilters = () => update({ q: '', types: [], sort: 'trending', sortChosen: false });

  return (
    <>
      <div className="mp-toolbar">
        <SearchField value={state.q} onCommit={(q) => update({ q }, true)} />
        <label className="mp-toolbar__sort">
          <span>{t('workflow.marketplace.sort.label')}</span>
          <select
            value={state.sort}
            onChange={(event) => choose(event.target.value as ExploreSort)}
          >
            {EXPLORE_SORTS.map((sort) => (
              <option key={sort} value={sort}>
                {t(`workflow.marketplace.sort.${sort}`)}
              </option>
            ))}
          </select>
        </label>
      </div>
      <StepTypeChips state={state} update={update} />

      {!filtered && (
        <Row
          id="mp-row-recommended"
          title={t('workflow.marketplace.rows.recommended')}
          items={recommended.data ?? []}
        />
      )}

      <PagedCards
        query={results}
        heading={t('workflow.marketplace.results.heading')}
        card={(item) => (
          <MarketplaceCard item={item} showcase={showcases.get(item.workflow.id ?? '')} />
        )}
        itemKey={itemKey}
        filter={isListed}
        viewMode={viewMode}
        onViewModeChange={onViewModeChange}
        empty={
          filtered ? (
            <StatusBlock
              kind="empty"
              message={t('common.state.noMatch')}
              action={{ label: t('common.state.clearFilters'), onClick: clearFilters }}
            />
          ) : (
            <p className="mp-empty">{t('workflow.marketplace.results.empty')}</p>
          )
        }
      />
    </>
  );
}

function SavedPanel({
  viewMode,
  onViewModeChange,
}: Readonly<{
  viewMode: CardsViewMode;
  onViewModeChange: (mode: CardsViewMode) => void;
}>) {
  const { t } = useTranslation();
  const saved = useSavedWorkflows();
  const showcases = useShowcases(
    (saved.data?.items ?? []).filter(isListed).map((item) => item.workflow.id),
  );
  return (
    <PagedCards
      query={saved}
      heading={t('workflow.marketplace.results.savedHeading')}
      card={(item) => (
        <MarketplaceCard saved={item} showcase={showcases.get(item.workflow.id ?? '')} />
      )}
      itemKey={savedKey}
      filter={isListed}
      viewMode={viewMode}
      onViewModeChange={onViewModeChange}
      empty={
        <StatusBlock
          kind="empty"
          message={t('workflow.marketplace.results.savedEmpty')}
          action={{ label: t('workflow.marketplace.results.savedEmptyAction'), to: '/explore' }}
        />
      }
    />
  );
}

function ExploreTabs({
  tab,
  onSelect,
  counts,
}: Readonly<{
  tab: ExploreTab;
  onSelect: (tab: ExploreTab) => void;
  counts: Record<ExploreTab, number | undefined>;
}>) {
  const { t } = useTranslation();
  const buttons = useRef<Array<HTMLButtonElement | null>>([]);

  const onKeyDown = (event: KeyboardEvent<HTMLButtonElement>) => {
    const current = TABS.indexOf(tab);
    let next: number;
    if (event.key === 'Home') next = 0;
    else if (event.key === 'End') next = TABS.length - 1;
    else if (event.key === 'ArrowRight') next = (current + 1) % TABS.length;
    else if (event.key === 'ArrowLeft') next = (current - 1 + TABS.length) % TABS.length;
    else return;
    event.preventDefault();
    onSelect(TABS[next] ?? 'discover');
    buttons.current[next]?.focus();
  };

  return (
    <div role="tablist" className="mp-tabs" aria-label={t('workflow.marketplace.tabs.label')}>
      {TABS.map((name, index) => {
        const count = counts[name];
        return (
          <button
            key={name}
            ref={(element) => {
              buttons.current[index] = element;
            }}
            type="button"
            role="tab"
            id={`mp-tab-${name}`}
            aria-selected={tab === name}
            aria-controls="mp-panel"
            tabIndex={tab === name ? 0 : -1}
            className={`mp-tabs__tab${tab === name ? ' is-selected' : ''}`}
            onClick={() => onSelect(name)}
            onKeyDown={onKeyDown}
          >
            {t(`workflow.marketplace.tabs.${name}`)}
            {count !== undefined && (
              <span className="mp-tabs__count">{formatNumber(count, activeLocale())}</span>
            )}
          </button>
        );
      })}
    </div>
  );
}

/** `/explore` — browse the published workflows, or switch to the ones the member saved. */
export function ExplorePage() {
  const { t } = useTranslation();
  const locale = activeLocale();
  const [params, setParams] = useSearchParams();
  const [viewMode, setViewMode] = useState<CardsViewMode>(readExploreViewMode);
  const state = useMemo(() => parse(params), [params]);
  const stats = useMarketplaceStats();
  const counts = useWorkflowCounts();

  const changeViewMode = useCallback((mode: CardsViewMode) => {
    setViewMode(mode);
    saveExploreViewMode(mode);
  }, []);

  // The address is the page's state, so a value the page dropped is dropped from it too.
  useEffect(() => {
    if (!isCanonical(params)) setParams(serialize(state), { replace: true });
  }, [params, state, setParams]);

  const update = useCallback<Update>(
    (patch, replace = false) =>
      setParams((previous) => serialize({ ...parse(previous), ...patch }), { replace }),
    [setParams],
  );

  const totals = stats.data
    ? t('workflow.marketplace.totals', {
        workflows: t('workflow.marketplace.workflowCount', {
          count: stats.data.totalWorkflows,
          n: formatNumber(stats.data.totalWorkflows, locale),
        }),
        builders: t('workflow.marketplace.builderCount', {
          count: stats.data.totalBuilders,
          n: formatNumber(stats.data.totalBuilders, locale),
        }),
      })
    : null;

  return (
    <PageContainer variant="directory" className="mp-explore">
      <PageHeading
        title={t('workflow.marketplace.heading')}
        lede={t('workflow.marketplace.lede')}
      />
      {totals && <p className="mp-explore__totals">{totals}</p>}
      <ExploreTabs
        tab={state.tab}
        onSelect={(tab) => update({ tab })}
        counts={{ discover: stats.data?.totalWorkflows, saved: counts.data?.saved }}
      />
      <div
        role="tabpanel"
        id="mp-panel"
        aria-labelledby={`mp-tab-${state.tab}`}
        className="mp-explore__panel"
      >
        {state.tab === 'saved' ? (
          <SavedPanel viewMode={viewMode} onViewModeChange={changeViewMode} />
        ) : (
          <DiscoverPanel
            state={state}
            update={update}
            viewMode={viewMode}
            onViewModeChange={changeViewMode}
          />
        )}
      </div>
    </PageContainer>
  );
}
