import { setToken } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, settled, stubApi } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { RunHistoryPage } from './RunHistoryPage';

const WORKFLOW_ID = '3f2b8c1e-5a4d-4e7b-9c10-0a1b2c3d4e5f';

const COMPLETED = {
  id: 'a1',
  workflowId: WORKFLOW_ID,
  workflowName: 'Dub',
  title: 'Launch cut',
  status: 'completed',
  favorite: false,
  startedAt: '2026-11-02T10:00:00Z',
  finishedAt: '2026-11-02T10:02:30Z',
  durationSeconds: 150,
};

const SUMMARY = {
  days: 30,
  from: '2026-10-10',
  to: '2026-11-08',
  runs: 2,
  failed: 0,
  failureRate: 0,
  series: [{ day: '2026-11-08', runs: 2, failed: 0 }],
  topWorkflows: [{ workflowId: WORKFLOW_ID, name: 'Dub', runs: 2 }],
};

function page(items: unknown[], total = items.length) {
  return { status: 200, body: { items, page: 0, size: 20, total } };
}

function stubHistory(items: unknown[], extra: Parameters<typeof stubApi>[0] = {}) {
  return stubApi({
    'GET /api/v1/runs': page(items),
    'GET /api/v1/runs/workflows': { status: 200, body: [{ id: WORKFLOW_ID, name: 'Dub' }] },
    'GET /api/v1/runs/usage-summary': { status: 200, body: SUMMARY },
    ...extra,
  });
}

function renderPage(url = '/runs') {
  return renderRoute('/runs', url, <RunHistoryPage />);
}

describe('RunHistoryPage', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    setToken('t', true);
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('keeps the run when the delete dialog is cancelled and removes it when confirmed', async () => {
    let live = [COMPLETED];
    const calls = stubHistory([], {
      'GET /api/v1/runs': () => page(live),
      'DELETE /api/v1/runs/a1': () => {
        live = [];
        return { status: 204 };
      },
    });
    const user = userEvent.setup();
    const { queryClient } = renderPage();
    await screen.findByRole('link', { name: 'Open run Launch cut' });

    await user.click(screen.getByRole('button', { name: 'Actions for Launch cut' }));
    await user.click(screen.getByRole('menuitem', { name: 'Delete' }));
    await user.click(await screen.findByRole('button', { name: 'Keep run', hidden: true }));
    expect(calls.some((call) => call.method === 'DELETE')).toBe(false);
    expect(screen.getByRole('link', { name: 'Open run Launch cut' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Actions for Launch cut' }));
    await user.click(screen.getByRole('menuitem', { name: 'Delete' }));
    await user.click(await screen.findByRole('button', { name: 'Delete run', hidden: true }));

    await waitFor(() =>
      expect(screen.queryByRole('link', { name: 'Open run Launch cut' })).not.toBeInTheDocument(),
    );
    await settled(queryClient);
    expect(screen.getByText('You have no runs yet. Start one from a workflow.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Go to Workflows' })).toHaveAttribute('href', '/workflows');
  });

  it('sends the filters from the address, with local dates as Ho Chi Minh day bounds', async () => {
    const calls = stubHistory([COMPLETED]);
    renderPage(`/runs?status=error&workflowId=${WORKFLOW_ID}&from=2026-11-02&to=2026-11-03&favorite=1`);
    await screen.findByRole('link', { name: 'Open run Launch cut' });

    const listCall = calls.find((call) => call.path === '/api/v1/runs');
    expect(listCall).toBeDefined();
    const sent = vi.mocked(fetch).mock.calls.map(([input]) => String(input));
    const url = sent.map((input) => new URL(input, 'http://x')).find((input) =>
      input.pathname === '/api/v1/runs' && input.searchParams.get('size') === '20',
    );
    expect(Object.fromEntries(url?.searchParams ?? [])).toMatchObject({
      status: 'error',
      workflowId: WORKFLOW_ID,
      from: '2026-11-01T17:00:00Z',
      to: '2026-11-03T17:00:00Z',
      favorite: 'true',
    });
    expect(screen.getByLabelText('Status')).toHaveValue('error');
    expect(screen.getByRole('button', { name: 'Starred only' })).toHaveAttribute('aria-pressed', 'true');
  });

  it('shows the usage error as an inline error block with a retry above a working list', async () => {
    let usageCalls = 0;
    const calls = stubHistory([COMPLETED], {
      'GET /api/v1/runs/usage-summary': () => {
        usageCalls += 1;
        return usageCalls === 1 ? { status: 500, body: { status: 500 } } : { status: 200, body: SUMMARY };
      },
    });
    const user = userEvent.setup();
    renderPage();

    expect(await screen.findByRole('link', { name: 'Open run Launch cut' })).toBeInTheDocument();
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveClass('status-block', 'status-block--error');
    expect(alert).toHaveTextContent('Could not load the usage figures.');

    await user.click(within(alert).getByRole('button', { name: 'Try again' }));
    await user.click(await screen.findByText('Usage details'));

    expect(await screen.findByRole('img', { name: 'Runs per day' })).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(calls.filter((call) => call.path === '/api/v1/runs/usage-summary')).toHaveLength(2);
  });

  it('switches the usage window and refetches', async () => {
    const calls = stubHistory([COMPLETED]);
    const user = userEvent.setup();
    renderPage();
    await screen.findByRole('link', { name: 'Open run Launch cut' });
    expect(within(screen.getByRole('group', { name: 'Period' })).getAllByRole('button')).toHaveLength(3);

    await user.click(screen.getByRole('button', { name: '7 days' }));
    await waitFor(() =>
      expect(screen.getByRole('button', { name: '7 days' })).toHaveAttribute('aria-pressed', 'true'),
    );
    expect(calls.filter((call) => call.path === '/api/v1/runs/usage-summary').length).toBeGreaterThan(1);
    await user.click(await screen.findByText('Usage details'));
    expect(screen.getByRole('img', { name: 'Runs per day' })).toBeInTheDocument();
  });

  it('counts all pending approvals and highlights the tab selected by the URL', async () => {
    stubHistory([], {
      'GET /api/v1/runs': () => {
        const url = new URL(String(vi.mocked(fetch).mock.calls.at(-1)?.[0]), 'http://test');
        return url.searchParams.get('status') === 'waiting_approval' ? page([], 27) : page([]);
      },
    });
    const user = userEvent.setup();
    renderPage('/runs?status=error');

    const hub = within(screen.getByRole('navigation', { name: 'Runs navigation' }));
    const all = hub.getByRole('link', { name: 'All runs' });
    const approval = await hub.findByRole('link', { name: 'Needs approval 27' });
    expect(all).toHaveAttribute('aria-current', 'page');
    expect(approval).toHaveAttribute('href', '/runs?status=waiting_approval');

    await user.click(approval);

    expect(approval).toHaveAttribute('aria-current', 'page');
    expect(all).not.toHaveAttribute('aria-current');
    expect(screen.getByLabelText('Status')).toHaveValue('waiting_approval');
  });

  it('uses completed and total from the same usage summary for the success rate', async () => {
    stubHistory([COMPLETED], {
      'GET /api/v1/runs/usage-summary': {
        status: 200,
        body: { ...SUMMARY, runs: 4, completed: 3, failed: 1, failureRate: 25 },
      },
    });
    renderPage();

    expect(await screen.findByText('75%')).toBeInTheDocument();
    const urls = vi.mocked(fetch).mock.calls.map(([input]) => new URL(String(input), 'http://test'));
    expect(urls.some((url) => url.searchParams.get('status') === 'completed')).toBe(false);
    expect(screen.getByRole('table', { name: 'Run history' })).toBeInTheDocument();
  });

  it('shows a dash when an older usage summary has no completed count', async () => {
    stubHistory([]);
    renderPage();

    const metric = await screen.findByText('Success rate');
    expect(metric.nextElementSibling).toHaveTextContent('—');
  });

  it('polls approvals at 15 seconds only while the count is positive', async () => {
    vi.useFakeTimers();
    try {
      let approvalReads = 0;
      let count = 0;
      stubHistory([], {
        'GET /api/v1/runs': () => {
          const url = new URL(String(vi.mocked(fetch).mock.calls.at(-1)?.[0]), 'http://test');
          if (url.searchParams.get('status') !== 'waiting_approval') return page([]);
          approvalReads += 1;
          return page([], count);
        },
      });
      const advance = (milliseconds: number) =>
        act(() => vi.advanceTimersByTimeAsync(milliseconds));
      renderPage();
      await advance(10);
      expect(approvalReads).toBe(1);

      count = 3;
      await advance(15_000);
      expect(approvalReads).toBe(1);
      await advance(45_000);
      expect(approvalReads).toBe(2);
      expect(screen.getByRole('link', { name: 'Needs approval 3' })).toBeInTheDocument();

      count = 0;
      await advance(15_000);
      expect(approvalReads).toBe(3);
      expect(screen.getByRole('link', { name: 'Needs approval 0' })).toBeInTheDocument();

      await advance(15_000);
      expect(approvalReads).toBe(3);
      await advance(45_000);
      expect(approvalReads).toBe(4);
    } finally {
      vi.useRealTimers();
    }
  });

  describe('result summary', () => {
    const RESULTS = 'GET /api/v1/assets/run-results';
    const summary = (patch: Record<string, unknown>) => ({
      status: 200,
      body: {
        results: [
          { runId: 'a1', count: 0, kinds: [], thumbnails: [], registration: 'none', ...patch },
        ],
      },
    });

    it('shows the count and the thumbnails of a run that produced files', async () => {
      stubHistory([COMPLETED], {
        [RESULTS]: summary({
          count: 3,
          registration: 'done',
          thumbnails: [{ url: 'https://files/a.png' }, { url: 'https://files/b.png' }],
        }),
      });
      const { container } = renderPage();
      expect(await screen.findByText('3 files')).toBeInTheDocument();
      const images = Array.from(container.querySelectorAll('.run-row img'));
      expect(images.map((image) => image.getAttribute('src'))).toEqual([
        'https://files/a.png',
        'https://files/b.png',
      ]);
      expect(images.every((image) => image.getAttribute('alt') === '')).toBe(true);
    });

    it('shows "Saving files…" and no count while the registration is pending', async () => {
      stubHistory([COMPLETED], { [RESULTS]: summary({ registration: 'pending' }) });
      renderPage();
      expect(await screen.findByText('Saving files…')).toBeInTheDocument();
      expect(screen.queryByText(/\d+ files?$/)).not.toBeInTheDocument();
    });

    it('turns "Saving files…" into the count without a reload', async () => {
      vi.useFakeTimers({ shouldAdvanceTime: true });
      try {
        let registered = false;
        const calls = stubHistory([COMPLETED], {
          [RESULTS]: () =>
            registered
              ? summary({ count: 2, registration: 'done' })
              : summary({ registration: 'pending' }),
        });
        renderPage();
        await screen.findByText('Saving files…');

        registered = true;
        await act(() => vi.advanceTimersByTimeAsync(5_000));
        expect(await screen.findByText('2 files')).toBeInTheDocument();
        expect(screen.queryByText('Saving files…')).not.toBeInTheDocument();
        expect(calls.filter((call) => call.path === '/api/v1/assets/run-results')).toHaveLength(2);
      } finally {
        vi.useRealTimers();
      }
    });

    it("polls only the pending run and keeps a done row's thumbnail URL across polls", async () => {
      vi.useFakeTimers({ shouldAdvanceTime: true });
      try {
        const second = { ...COMPLETED, id: 'a2', title: 'Second cut' };
        const requested: string[][] = [];
        let signatures = 0;
        let registered = false;
        stubHistory([COMPLETED, second], {
          [RESULTS]: () => {
            const url = String(vi.mocked(fetch).mock.calls.at(-1)?.[0]);
            const ids = new URLSearchParams(url.split('?')[1]).getAll('runId');
            requested.push(ids);
            // Each request signs afresh, as the object store does: a run asked about again gets a new URL.
            signatures += 1;
            return {
              status: 200,
              body: {
                results: ids.map((runId) =>
                  runId === 'a2' && !registered
                    ? { runId, count: 0, kinds: [], thumbnails: [], registration: 'pending' }
                    : {
                        runId,
                        count: 1,
                        kinds: ['image'],
                        thumbnails: [{ url: `https://files/${runId}.png?sig=${signatures}` }],
                        registration: 'done',
                      },
                ),
              },
            };
          },
        });
        const { container } = renderPage();
        await screen.findByText('Saving files…');
        const sources = () =>
          Array.from(container.querySelectorAll('.run-row img')).map((image) =>
            image.getAttribute('src'),
          );
        expect(sources()).toEqual(['https://files/a1.png?sig=1']);

        await act(() => vi.advanceTimersByTimeAsync(5_000));
        expect(requested).toEqual([['a1', 'a2'], ['a2']]);
        expect(sources()).toEqual(['https://files/a1.png?sig=1']);

        registered = true;
        await act(() => vi.advanceTimersByTimeAsync(5_000));
        await waitFor(() => expect(screen.queryByText('Saving files…')).not.toBeInTheDocument());
        expect(requested).toEqual([['a1', 'a2'], ['a2'], ['a2']]);
        expect(sources()).toEqual(['https://files/a1.png?sig=1', 'https://files/a2.png?sig=3']);

        await act(() => vi.advanceTimersByTimeAsync(15_000));
        expect(requested).toHaveLength(3);
      } finally {
        vi.useRealTimers();
      }
    });

    it('refreshes the summary of a run that finished after the summary was taken', async () => {
      const running = { ...COMPLETED, status: 'running', finishedAt: null, durationSeconds: null };
      let finished = false;
      const requested: string[][] = [];
      stubHistory([COMPLETED], {
        'GET /api/v1/runs': () => page([finished ? COMPLETED : running]),
        [RESULTS]: () => {
          const url = String(vi.mocked(fetch).mock.calls.at(-1)?.[0]);
          requested.push(new URLSearchParams(url.split('?')[1]).getAll('runId'));
          return finished ? summary({ count: 2, registration: 'done' }) : summary({});
        },
      });
      const { queryClient, container } = renderPage();
      await screen.findByRole('link', { name: 'Open run Launch cut' });
      await waitFor(() => expect(requested).toHaveLength(1));
      expect(container.querySelector('.run-result')).toBeNull();

      finished = true;
      await act(() => queryClient.invalidateQueries({ queryKey: ['run-history'] }));

      expect(await screen.findByText('2 files')).toBeInTheDocument();
      expect(requested).toEqual([['a1'], ['a1']]);
    });

    it('leaves every row as it was when the summary request fails', async () => {
      stubHistory([COMPLETED], { [RESULTS]: { status: 503, body: { status: 503 } } });
      const { queryClient, container } = renderPage();
      await screen.findByRole('link', { name: 'Open run Launch cut' });
      await waitFor(
        () => expect(queryClient.getQueryState(['run-results', ['a1']])?.status).toBe('error'),
        { timeout: 4_000 },
      );

      expect(container.querySelector('.run-result')).toBeNull();
      expect(screen.queryByRole('alert')).not.toBeInTheDocument();
      expect(container.querySelector('.run-row__workflow')).toHaveTextContent('Dub');
    });
  });

  it('moves focus with arrow keys in the run actions menu and restores it on Escape', async () => {
    stubHistory([COMPLETED]);
    const user = userEvent.setup();
    renderPage();
    const trigger = await screen.findByRole('button', { name: 'Actions for Launch cut' });

    trigger.focus();
    await user.keyboard('{Enter}');
    const rename = screen.getByRole('menuitem', { name: 'Rename' });
    const remove = screen.getByRole('menuitem', { name: 'Delete' });
    expect(rename).toHaveFocus();
    await user.keyboard('{ArrowDown}');
    expect(remove).toHaveFocus();
    await user.keyboard('{ArrowUp}');
    expect(rename).toHaveFocus();
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(trigger).toHaveFocus();
  });

  it('renders CV Checker runs without detail link, keeps actions menu, and normalizes workflow name', async () => {
    const cvRun = {
      ...COMPLETED,
      id: 'cv-1',
      title: 'CV_Nguyen_An.pdf',
      workflowName: 'CV Checker (Evaluate & Recommend Jobs)',
    };
    stubHistory([cvRun, COMPLETED]);
    renderPage();

    expect(await screen.findByText('CV_Nguyen_An.pdf')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /CV_Nguyen_An\.pdf/i })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Actions for CV_Nguyen_An.pdf' })).toBeInTheDocument();
    expect(screen.getByText('CV Checker')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Launch cut/i })).toHaveAttribute('href', `/runs/${COMPLETED.id}`);
    expect(screen.getByRole('button', { name: 'Actions for Launch cut' })).toBeInTheDocument();
  });

  it('keeps the detail link of a run of a copied CV Checker workflow', async () => {
    const copyRun = {
      ...COMPLETED,
      id: 'copy-1',
      title: undefined,
      workflowName: 'CV Checker (Evaluate & Recommend Jobs)',
    };
    stubHistory([copyRun]);
    renderPage();

    expect(await screen.findByRole('link', { name: /^Open run/ })).toHaveAttribute('href', '/runs/copy-1');
  });
});
