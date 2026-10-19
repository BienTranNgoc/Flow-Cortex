import { authHeaders, listMyRuns, unwrap, type MemberRunResponse } from '@flow-cortex/api-client';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { displayInput } from '../features/workflow/runInput';
import './RunsPage.css';

type StatusFilter = 'all' | 'completed' | 'error' | 'waiting_approval' | 'running' | 'cancelled';
type Tone = 'success' | 'failure' | 'waiting' | 'running' | 'cancelled';

interface FilterOption {
  readonly label: string;
  readonly emptyText: string;
}

const FILTERS: Record<StatusFilter, FilterOption> = {
  all: { label: 'All', emptyText: "You haven't run a workflow yet." },
  completed: { label: 'Succeeded', emptyText: 'No succeeded runs.' },
  error: { label: 'Failed', emptyText: 'No failed runs.' },
  waiting_approval: { label: 'Waiting for review', emptyText: 'No runs waiting for review.' },
  running: { label: 'Running', emptyText: 'No running runs.' },
  cancelled: { label: 'Cancelled', emptyText: 'No cancelled runs.' },
};

const FILTER_ORDER: readonly StatusFilter[] = [
  'all',
  'completed',
  'error',
  'waiting_approval',
  'running',
  'cancelled',
];

// A stopping run keeps running until its in-flight step finishes, so it reads as Running.
const STATUS_DISPLAY: Readonly<Record<string, { label: string; tone: Tone }>> = {
  completed: { label: 'Succeeded', tone: 'success' },
  error: { label: 'Failed', tone: 'failure' },
  waiting_approval: { label: 'Waiting for review', tone: 'waiting' },
  running: { label: 'Running', tone: 'running' },
  cancelling: { label: 'Running', tone: 'running' },
  cancelled: { label: 'Cancelled', tone: 'cancelled' },
};

function statusDisplay(status: string): { label: string; tone: Tone } {
  return STATUS_DISPLAY[status] ?? { label: status, tone: 'cancelled' };
}

function formatDuration(seconds: number): string {
  if (seconds < 60) return `${Math.round(seconds)}s`;
  const mins = Math.floor(seconds / 60);
  const secs = Math.round(seconds % 60);
  if (mins < 60) return secs > 0 ? `${mins}m ${secs}s` : `${mins}m`;
  const hours = Math.floor(mins / 60);
  const remMins = mins % 60;
  return remMins > 0 ? `${hours}h ${remMins}m` : `${hours}h`;
}

/** A run without `finishedAt` has not ended, so its duration is the time elapsed so far. */
function runDuration(run: MemberRunResponse): string {
  const end = run.finishedAt ? new Date(run.finishedAt).getTime() : Date.now();
  return formatDuration(Math.max(0, (end - new Date(run.startedAt).getTime()) / 1000));
}

const startedFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

function useMyRunsQuery(filter: StatusFilter, page: number) {
  return useQuery({
    queryKey: ['my-runs', filter, page],
    queryFn: () =>
      unwrap(listMyRuns({ page, ...(filter === 'all' ? {} : { status: filter }) }, authHeaders())),
    // Keeps the list and pager mounted between pages, so keyboard focus stays on Next/Previous.
    placeholderData: keepPreviousData,
  });
}

function RunRow({ run }: { readonly run: MemberRunResponse }) {
  const { label, tone } = statusDisplay(run.status);
  const input = displayInput(run.input);
  return (
    <li className="runs-page__row">
      <div className="runs-page__row-main">
        <Link to={`/workflows/${run.workflowId}/runs/${run.id}`} className="runs-page__row-name">
          {run.workflowName}
        </Link>
        <span className={`runs-page__pill runs-page__pill--${tone}`} data-tone={tone}>
          {tone === 'running' && <span className="runs-page__pill-spinner" aria-hidden="true" />}
          {label}
        </span>
      </div>

      <dl className="runs-page__row-meta-grid">
        {input && (
          <div className="runs-page__row-input">
            <dt>Input</dt>
            <dd>{input}</dd>
          </div>
        )}
        <div>
          <dt>Started</dt>
          <dd>
            <time dateTime={run.startedAt}>{startedFormat.format(new Date(run.startedAt))}</time>
          </dd>
        </div>
        <div>
          <dt>Duration</dt>
          <dd>{run.finishedAt ? runDuration(run) : `${runDuration(run)} so far`}</dd>
        </div>
      </dl>
    </li>
  );
}

/** `/runs` — the signed-in member's own runs, newest first, filtered by status on the server. */
export function RunsPage() {
  const [filter, setFilter] = useState<StatusFilter>('all');
  const [page, setPage] = useState(0);
  const runsQuery = useMyRunsQuery(filter, page);
  const data = runsQuery.isError ? undefined : runsQuery.data;

  const choose = (next: StatusFilter) => {
    setFilter(next);
    setPage(0);
  };

  const pageCount = data ? Math.max(1, Math.ceil(data.total / data.size)) : 1;
  const hasNext = data ? (data.page + 1) * data.size < data.total : false;

  return (
    <main className="runs-page">
      <header className="runs-page__header">
        <p className="eyebrow">RUN HISTORY</p>
        <h1>Recent runs</h1>
        <p className="runs-page__subtitle">
          Track every pipeline you started: what is running, what needs your review, and what failed.
        </p>
      </header>

      <fieldset className="runs-page__filters">
        <legend className="visually-hidden">Filter by status</legend>
        {FILTER_ORDER.map((value) => (
          <button
            key={value}
            type="button"
            aria-pressed={filter === value}
            className={`runs-page__filter${filter === value ? ' is-active' : ''}`}
            onClick={() => choose(value)}
          >
            {FILTERS[value].label}
          </button>
        ))}
      </fieldset>

      {runsQuery.isPending && <output className="runs-page__status">Loading runs…</output>}

      {runsQuery.isError && (
        <div role="alert" className="runs-page__error">
          <p>Couldn&apos;t load your runs. Try again.</p>
          <button
            type="button"
            className="cortex-btn cortex-btn--ghost runs-page__action"
            onClick={() => void runsQuery.refetch()}
            disabled={runsQuery.isFetching}
          >
            Retry
          </button>
        </div>
      )}

      {data?.total === 0 && (
        <div className="runs-page__empty">
          <p role="status">{FILTERS[filter].emptyText}</p>
          {filter === 'all' ? (
            <Link to="/workflows" className="cortex-btn cortex-btn--ghost runs-page__action">
              Workflows
            </Link>
          ) : (
            <button
              type="button"
              className="cortex-btn cortex-btn--ghost runs-page__action"
              onClick={() => choose('all')}
            >
              Show all
            </button>
          )}
        </div>
      )}

      {data && data.total > 0 && (
        <>
          <ul className="runs-page__list" aria-busy={runsQuery.isPlaceholderData}>
            {data.items.map((run) => (
              <RunRow key={run.id} run={run} />
            ))}
          </ul>

          <nav className="runs-page__pager" aria-label="Run pages">
            <button
              type="button"
              className="cortex-btn cortex-btn--ghost runs-page__action"
              aria-label="Previous page"
              onClick={() => setPage((current) => Math.max(0, current - 1))}
              disabled={page === 0}
            >
              ← Previous
            </button>
            <span className="runs-page__pager-label">
              Page {data.page + 1} of {pageCount} · {data.total} {data.total === 1 ? 'run' : 'runs'}
            </span>
            <button
              type="button"
              className="cortex-btn cortex-btn--ghost runs-page__action"
              aria-label="Next page"
              onClick={() => setPage((current) => current + 1)}
              disabled={!hasNext}
            >
              Next →
            </button>
          </nav>
        </>
      )}
    </main>
  );
}
