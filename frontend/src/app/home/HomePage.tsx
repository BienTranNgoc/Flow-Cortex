import type { RunHistoryRowResponse, WorkflowResponse } from '@flow-cortex/api-client';
import { ArrowRight } from '@phosphor-icons/react';
import { useMemo, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { useMeQuery } from '../../features/auth/useAuth';
import { formatCredits } from '../../features/credits/formatCredits';
import { WorkflowIcon } from '../../features/dashboard/WorkflowIcon';
import { iconForWorkflow } from '../../features/dashboard/workflowIconKey';
import { metaFor } from '../../features/dashboard/workflowMeta';
import { formatStart, runName } from '../../features/runHistory/runDisplay';
import { useRunTrayQuery } from '../../features/runHistory/useRunHistory';
import { isHiddenAdVideoWorkflow } from '../../features/workflow/ad-video/adVideoSchemas';
import { useCapabilitiesQuery } from '../../features/workflow/useCapabilities';
import { useWorkflowsQuery } from '../../features/workflow/useWorkflows';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { problemDetailOf } from '../../lib/problemMessage';
import { BusyRegion } from '../BusyRegion';
import { PageContainer } from '../layout/PageContainer';
import { Skeleton } from '../Skeleton';
import { StatusBlock } from '../StatusBlock';
import { useFeatures } from '../useFeatures';
import { HomeHero } from './HomeHero';
import { HomeShowcase, type ShowcaseCardItem } from './HomeShowcase';
import { coverAsset, coverForWorkflow } from './workflowCover';
import './HomePage.css';

const HOME_WORKFLOW_TABS = ['popular', 'recent', 'saved'] as const;
type HomeWorkflowTab = (typeof HOME_WORKFLOW_TABS)[number];

interface LaunchpadCardItem {
  readonly key: string;
  readonly to: string;
  readonly title: string;
  readonly description: string;
  readonly categoryLabel: string;
  readonly metaLabel: string;
  readonly coverSrc: string | null;
  readonly iconKey?: ReturnType<typeof iconForWorkflow>;
  readonly featured: boolean;
}

const PLACEHOLDER_CARDS = 3;
const MAX_HOME_CARDS = 6;
const MAX_ATTENTION_ROWS = 2;
const MAX_RECENT_RUNS = 3;
const EMPTY_RUNS: readonly RunHistoryRowResponse[] = [];

function HomeSkeleton({ label }: Readonly<{ label: string }>) {
  return (
    <PageContainer variant="launchpad" className="launchpad home-page">
      <BusyRegion label={label}>
        <Skeleton shape="row" />
        <div className="launchpad-cover-grid">
          <Skeleton shape="card" count={PLACEHOLDER_CARDS} />
        </div>
      </BusyRegion>
    </PageContainer>
  );
}

function statusPillClass(status: RunHistoryRowResponse['status']): string {
  switch (status) {
    case 'waiting_approval':
      return 'status-pill status-pill--review';
    case 'running':
    case 'cancelling':
      return 'status-pill status-pill--running';
    case 'completed':
      return 'status-pill status-pill--succeeded';
    case 'error':
      return 'status-pill status-pill--failed';
    default:
      return 'status-pill status-pill--draft';
  }
}

function sortAttentionRuns(runs: readonly RunHistoryRowResponse[]): RunHistoryRowResponse[] {
  return [...runs].sort((a, b) => {
    const aReview = a.status === 'waiting_approval' ? 0 : 1;
    const bReview = b.status === 'waiting_approval' ? 0 : 1;
    return aReview - bReview;
  });
}

function mergeRecentRuns(
  active: readonly RunHistoryRowResponse[],
  recent: readonly RunHistoryRowResponse[],
): RunHistoryRowResponse[] {
  const seen = new Set<string>();
  const merged: RunHistoryRowResponse[] = [];
  for (const run of [...sortAttentionRuns(active), ...recent]) {
    if (seen.has(run.id)) continue;
    seen.add(run.id);
    merged.push(run);
    if (merged.length >= MAX_RECENT_RUNS) break;
  }
  return merged;
}

function toCardItem(
  workflow: WorkflowResponse,
  t: ReturnType<typeof useTranslation>['t'],
  locale: ReturnType<typeof activeLocale>,
): LaunchpadCardItem {
  const meta = metaFor(workflow, t);
  const cover = coverForWorkflow(workflow);
  const steps = workflow.steps?.length ?? 0;
  const metaLabel =
    typeof workflow.estimatedCredits === 'number' && workflow.estimatedCredits > 0
      ? `~${formatCredits(workflow.estimatedCredits, locale)}`
      : t('dashboard.card.steps', { count: steps, n: formatNumber(steps, locale) });

  return {
    key: workflow.id ?? workflow.name ?? 'workflow',
    to: workflow.id ? `/workflows/${workflow.id}` : '/workflows',
    title: workflow.name ?? t('dashboard.card.untitled'),
    description: meta.description,
    categoryLabel: t(`dashboard.filter.${meta.category}`),
    metaLabel,
    coverSrc: cover?.src ?? null,
    iconKey: iconForWorkflow(workflow.name),
    featured: cover !== null,
  };
}

export function HomePage() {
  const { t } = useTranslation();
  const locale = activeLocale();
  const features = useFeatures();
  const meQuery = useMeQuery();
  const workflowsQuery = useWorkflowsQuery();
  const capabilitiesQuery = useCapabilitiesQuery();
  const trayQuery = useRunTrayQuery();
  const [activeTab, setActiveTab] = useState<HomeWorkflowTab>('popular');

  const workflows = useMemo(
    () =>
      (workflowsQuery.data ?? []).filter(
        (workflow) => !isHiddenAdVideoWorkflow(workflow.id, capabilitiesQuery.data),
      ),
    [workflowsQuery.data, capabilitiesQuery.data],
  );

  const activeRuns = trayQuery.data?.active ?? EMPTY_RUNS;
  const recentTrayRuns = trayQuery.data?.recent ?? EMPTY_RUNS;
  const attentionRuns = useMemo(
    () => sortAttentionRuns(activeRuns).slice(0, MAX_ATTENTION_ROWS),
    [activeRuns],
  );
  const continueRuns = useMemo(
    () => mergeRecentRuns(activeRuns, recentTrayRuns),
    [activeRuns, recentTrayRuns],
  );

  const cvCheckCard: LaunchpadCardItem = useMemo(
    () => ({
      key: 'cv-check-featured',
      to: '/check-cv',
      title: t('cvCheck.card.title', 'CV Checker'),
      description: t(
        'cvCheck.card.description',
        'Upload your PDF CV for international ATS scoring, STAR bullet optimization, and matching job recommendations.',
      ),
      categoryLabel: 'ATS · CV',
      metaLabel: t('dashboard.card.steps', { count: 4, n: formatNumber(4, locale) }),
      coverSrc: coverAsset('cv-check'),
      featured: true,
    }),
    [t, locale],
  );

  const showcaseItems = useMemo<ShowcaseCardItem[]>(() => {
    const items: ShowcaseCardItem[] = [
      {
        key: 'showcase-cv-check',
        to: '/check-cv',
        title: cvCheckCard.title,
        description: cvCheckCard.description,
        badge: t('common.home.showcase.badgeTool'),
        coverSrc: coverAsset('cv-check'),
      },
    ];
    const featuredWorkflow = workflows.find((w) => coverForWorkflow(w) !== null);
    if (featuredWorkflow) {
      const card = toCardItem(featuredWorkflow, t, locale);
      if (card.coverSrc) {
        items.push({
          key: `showcase-${card.key}`,
          to: card.to,
          title: card.title,
          description: card.description,
          badge: t('common.home.showcase.badgeWorkflow'),
          coverSrc: card.coverSrc,
        });
      }
    }
    return items;
  }, [cvCheckCard, workflows, t, locale]);

  const displayedCards = useMemo<LaunchpadCardItem[]>(() => {
    if (activeTab === 'saved') {
      return workflows
        .filter((w) => w.bookmarked)
        .slice(0, MAX_HOME_CARDS)
        .map((w) => toCardItem(w, t, locale));
    }

    if (activeTab === 'recent') {
      const recentIds: string[] = [];
      for (const run of [...activeRuns, ...recentTrayRuns]) {
        if (run.workflowId && !recentIds.includes(run.workflowId)) {
          recentIds.push(run.workflowId);
        }
      }
      const byId = new Map(workflows.map((w) => [w.id, w]));
      return recentIds
        .map((id) => byId.get(id))
        .filter((w): w is WorkflowResponse => w !== undefined)
        .slice(0, MAX_HOME_CARDS)
        .map((w) => toCardItem(w, t, locale));
    }

    const mapped = workflows.map((w) => toCardItem(w, t, locale));
    const prioritized = [...mapped].sort((a, b) => Number(b.featured) - Number(a.featured));
    return [cvCheckCard, ...prioritized].slice(0, MAX_HOME_CARDS);
  }, [activeTab, workflows, activeRuns, recentTrayRuns, cvCheckCard, t, locale]);

  if (meQuery.isLoading) return <HomeSkeleton label={t('common.home.loading')} />;
  if (meQuery.isError) {
    return (
      <PageContainer variant="launchpad" className="launchpad home-page">
        <StatusBlock
          kind="error"
          message={t('common.home.loadProfileError')}
          action={{ label: t('common.state.retry'), onClick: () => void meQuery.refetch() }}
        />
      </PageContainer>
    );
  }
  if (!meQuery.data) return <HomeSkeleton label={t('common.home.loading')} />;

  const name = meQuery.data.name?.trim();
  const greeting = name ? t('common.home.greeting', { name }) : t('common.home.greetingNoName');
  const workflowsReady = !workflowsQuery.isLoading && !workflowsQuery.isError;
  let trayStatus: ReactNode = null;
  if (!trayQuery.data) {
    trayStatus = trayQuery.isError ? (
      <StatusBlock
        kind="error"
        message={t('runHistory.tray.loadError')}
        action={{ label: t('runHistory.tray.retry'), onClick: () => void trayQuery.refetch() }}
      />
    ) : (
      <BusyRegion label={t('common.home.loading')}>
        <Skeleton shape="row" />
      </BusyRegion>
    );
  }

  return (
    <PageContainer variant="launchpad" className="launchpad home-page" data-testid="home-page">
      <HomeHero greeting={greeting} features={features} />

      <div className="home-curated">
        <aside className="home-attention" aria-label={t('common.home.attentionTitle')}>
          <div className="home-attention__head">
            <span className="home-attention__label">{t('common.home.attentionTitle')}</span>
            <Link to="/runs" className="home-attention__link">
              {t('common.home.openRuns')}
              <ArrowRight size={14} weight="bold" aria-hidden="true" />
            </Link>
          </div>
          <div className="home-attention__body">
            {trayStatus ??
              (attentionRuns.length > 0 ? (
                <ul className="home-attention__list">
                  {attentionRuns.map((run) => (
                    <li key={run.id}>
                      <Link to={`/runs/${run.id}`} className="home-attention__row">
                        <span className="home-attention__name">{runName(run)}</span>
                        <span className={statusPillClass(run.status)}>
                          {t(`runHistory.status.${run.status}`)}
                        </span>
                      </Link>
                    </li>
                  ))}
                </ul>
              ) : (
                <p className="home-attention__empty">{t('common.home.attentionEmpty')}</p>
              ))}
          </div>
        </aside>

        <HomeShowcase items={showcaseItems} loading={workflowsQuery.isLoading} />

        <section
          className="launchpad-cards"
          data-testid="home-section-foryou"
          aria-labelledby="launchpad-cards-title"
        >
          <header className="launchpad-cards__head">
            <div className="launchpad-cards__title-group">
              <h2 id="launchpad-cards-title" className="home-section-title">
                {t('common.home.popularTitle')}
              </h2>
              <fieldset className="launchpad-pill-tabs">
                <legend className="visually-hidden">{t('common.home.tabs.label')}</legend>
                {HOME_WORKFLOW_TABS.map((tab) => (
                  <button
                    key={tab}
                    type="button"
                    className={
                      activeTab === tab ? 'launchpad-pill-tab is-active' : 'launchpad-pill-tab'
                    }
                    aria-pressed={activeTab === tab}
                    onClick={() => setActiveTab(tab)}
                  >
                    {t(`common.home.tabs.${tab}`)}
                  </button>
                ))}
              </fieldset>
            </div>
            <Link to="/workflows" className="launchpad-section-link">
              {t('common.home.viewAll')}
              <ArrowRight size={14} weight="bold" aria-hidden="true" />
            </Link>
          </header>

          {workflowsQuery.isError && (
            <StatusBlock
              kind="error"
              message={problemDetailOf(workflowsQuery.error) ?? t('common.home.loadWorkflowsError')}
              action={{
                label: t('common.state.retry'),
                onClick: () => void workflowsQuery.refetch(),
              }}
            />
          )}

          {workflowsReady &&
            activeTab === 'recent' &&
            displayedCards.length === 0 &&
            (trayStatus ?? (
              <StatusBlock
                kind="empty"
                message={t('common.home.emptyRecentWorkflows')}
                action={{ label: t('common.home.viewAll'), to: '/workflows' }}
              />
            ))}

          {workflowsReady && activeTab === 'saved' && displayedCards.length === 0 && (
            <StatusBlock
              kind="empty"
              message={t('common.home.emptySavedWorkflows')}
              action={{ label: t('common.home.exploreTemplates'), to: '/explore' }}
            />
          )}

          {(workflowsQuery.isLoading || (workflowsReady && displayedCards.length > 0)) && (
            <div className="launchpad-cover-grid" aria-busy={workflowsQuery.isLoading || undefined}>
              {workflowsQuery.isLoading ? (
                <Skeleton shape="card" count={PLACEHOLDER_CARDS} />
              ) : (
                displayedCards.map((card) => (
                  <Link
                    key={card.key}
                    to={card.to}
                    className="launchpad-cover-card"
                    aria-label={t('dashboard.card.open', { name: card.title })}
                  >
                    <div className="launchpad-cover-card__media">
                      {activeTab === 'popular' && card.featured && (
                        <span className="launchpad-cover-card__badge">
                          {t('common.home.badgePopular')}
                        </span>
                      )}
                      {card.coverSrc ? (
                        <img
                          src={card.coverSrc}
                          alt=""
                          className="launchpad-cover-card__img"
                          loading="lazy"
                        />
                      ) : (
                        <div className="launchpad-cover-card__fallback" aria-hidden="true">
                          {card.iconKey && <WorkflowIcon icon={card.iconKey} size={36} />}
                        </div>
                      )}
                    </div>
                    <div className="launchpad-cover-card__body">
                      <h3 className="launchpad-cover-card__title">{card.title}</h3>
                      <p className="launchpad-cover-card__desc">{card.description}</p>
                      <div className="launchpad-cover-card__foot">
                        <div className="launchpad-cover-card__chips">
                          <span className="launchpad-cover-card__chip">{card.categoryLabel}</span>
                          <span className="launchpad-cover-card__chip">{card.metaLabel}</span>
                        </div>
                        <span className="launchpad-cover-card__cta" aria-hidden="true">
                          {t('common.home.cardCta')}
                          <ArrowRight size={14} weight="bold" />
                        </span>
                      </div>
                    </div>
                  </Link>
                ))
              )}
            </div>
          )}
        </section>

        <section
          className="launchpad-recent"
          data-testid="home-section-recent"
          aria-labelledby="launchpad-recent-title"
        >
          <header className="launchpad-cards__head">
            <h2 id="launchpad-recent-title" className="home-section-title">
              {t('common.home.recentRunsTitle')}
            </h2>
            <Link to="/runs" className="launchpad-section-link">
              {t('common.home.viewAllHistory')}
              <ArrowRight size={14} weight="bold" aria-hidden="true" />
            </Link>
          </header>

          {trayStatus ??
            (continueRuns.length === 0 ? (
              <StatusBlock
                kind="empty"
                message={t('common.home.emptyRecentRuns')}
                action={{ label: t('common.home.viewAll'), to: '/workflows' }}
              />
            ) : (
              <div className="launchpad-recent-grid">
                {continueRuns.map((run) => {
                  const isReview = run.status === 'waiting_approval';
                  const isCompleted = run.status === 'completed';
                  let ctaLabel = t('common.home.recentAction.inspect');
                  if (isReview) {
                    ctaLabel = t('common.home.recentAction.review');
                  } else if (isCompleted) {
                    ctaLabel = t('common.home.recentAction.completed');
                  }
                  const metaParts = [formatStart(run.startedAt)];
                  if (typeof run.creditsCharged === 'number' && run.creditsCharged > 0) {
                    metaParts.push(formatCredits(run.creditsCharged, locale));
                  }

                  return (
                    <article key={run.id} className="launchpad-recent-card">
                      <div className="launchpad-recent-card__well">
                        <div className="launchpad-recent-card__well-row">
                          <span className="launchpad-recent-card__wf">{run.workflowName}</span>
                          <span className={statusPillClass(run.status)}>
                            {t(`runHistory.status.${run.status}`)}
                          </span>
                        </div>
                      </div>
                      <div className="launchpad-recent-card__info">
                        <h3 className="launchpad-recent-card__title">{runName(run)}</h3>
                        <p className="launchpad-recent-card__meta">{metaParts.join(' · ')}</p>
                      </div>
                      <Link
                        to={`/runs/${run.id}`}
                        className={
                          isReview
                            ? 'cortex-btn cortex-btn--primary launchpad-recent-card__btn'
                            : 'cortex-btn cortex-btn--ghost launchpad-recent-card__btn'
                        }
                      >
                        {ctaLabel}
                        <ArrowRight size={14} weight="bold" aria-hidden="true" />
                      </Link>
                    </article>
                  );
                })}
              </div>
            ))}
        </section>
      </div>
    </PageContainer>
  );
}
