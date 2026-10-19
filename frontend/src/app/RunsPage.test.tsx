import { setToken, type MemberRunResponse, type PageViewMemberRunResponse } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, stubApi, type FakeReply } from '../test/fakeApi';
import { RunsPage } from './RunsPage';

function run(overrides: Partial<MemberRunResponse> & Pick<MemberRunResponse, 'id' | 'status'>): MemberRunResponse {
  return {
    workflowId: 'wf-dub',
    workflowName: 'Vietnamese Dub',
    startedAt: '2026-10-19T09:00:00Z',
    finishedAt: '2026-10-19T09:02:05Z',
    ...overrides,
  };
}

function page(items: MemberRunResponse[], total = items.length, pageIndex = 0): FakeReply {
  const body: PageViewMemberRunResponse = { items, page: pageIndex, size: 20, total };
  return { status: 200, body };
}

/** Query parameters of every `GET /api/v1/runs` request, in order. */
function runListParams(): URLSearchParams[] {
  return vi
    .mocked(fetch)
    .mock.calls.map(([url]) => new URL(String(url), 'http://localhost'))
    .filter((url) => url.pathname === '/api/v1/runs')
    .map((url) => url.searchParams);
}

function renderRuns() {
  return renderRoute(
    '/runs',
    '/runs',
    <RunsPage />,
    <>
      <Route path="/workflows/:workflowId/runs/:runId" element={<p>Run page</p>} />
      <Route path="/workflows" element={<p>Workflows page</p>} />
    </>,
  );
}

describe('RunsPage', () => {
  beforeEach(() => {
    setToken('t', false);
  });
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('lists each run with its workflow, input, status label and a link to its run page', async () => {
    const user = userEvent.setup();
    stubApi({
      'GET /api/v1/runs': page([
        run({ id: 'r1', status: 'completed', input: 'douyin_p1.mp4' }),
        run({ id: 'r2', status: 'error', workflowId: 'wf-probe', workflowName: 'Probe a Video' }),
        run({ id: 'r3', status: 'completed', workflowName: 'Product Video', input: '{"productName":"Mac mini"}' }),
      ]),
    });
    renderRuns();

    const rows = await screen.findAllByRole('listitem');
    expect(rows).toHaveLength(3);
    const [first, second, third] = rows as [HTMLElement, HTMLElement, HTMLElement];
    expect(within(third).queryByText('Input')).not.toBeInTheDocument();
    expect(third).not.toHaveTextContent('productName');
    expect(first).toHaveTextContent('Vietnamese Dub');
    expect(first).toHaveTextContent('douyin_p1.mp4');
    expect(first).toHaveTextContent('Succeeded');
    expect(first).toHaveTextContent('2m 5s');
    expect(second).toHaveTextContent('Probe a Video');
    expect(second).toHaveTextContent('Failed');
    expect(within(second).queryByText('Input')).not.toBeInTheDocument();

    const link = within(first).getByRole('link', { name: /Vietnamese Dub/ });
    expect(link).toHaveAttribute('href', '/workflows/wf-dub/runs/r1');
    await user.click(link);
    expect(await screen.findByText('Run page')).toBeInTheDocument();
  });

  it('asks the server for failed runs when Failed is picked', async () => {
    const user = userEvent.setup();
    stubApi({ 'GET /api/v1/runs': page([run({ id: 'r1', status: 'error' })]) });
    renderRuns();
    await screen.findAllByRole('listitem');

    await user.click(screen.getByRole('button', { name: 'Failed' }));

    await waitFor(() => expect(runListParams().at(-1)?.get('status')).toBe('error'));
    expect(runListParams()[0]?.has('status')).toBe(false);
  });

  it('points a member with no runs at Workflows', async () => {
    stubApi({ 'GET /api/v1/runs': page([]) });
    renderRuns();

    expect(await screen.findByText("You haven't run a workflow yet.")).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Workflows' })).toHaveAttribute('href', '/workflows');
    expect(screen.queryAllByRole('listitem')).toHaveLength(0);
  });

  it('names the filter when it has no runs and offers Show all', async () => {
    const user = userEvent.setup();
    stubApi({
      'GET /api/v1/runs': () =>
        runListParams().at(-1)?.get('status') === 'error'
          ? page([])
          : page([run({ id: 'r1', status: 'completed' })], 30),
    });
    renderRuns();
    await screen.findAllByRole('listitem');

    await user.click(screen.getByRole('button', { name: 'Failed' }));
    expect(await screen.findByText('No failed runs.')).toBeInTheDocument();
    expect(screen.queryByText("You haven't run a workflow yet.")).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Show all' }));
    expect(await screen.findAllByRole('listitem')).toHaveLength(1);
    expect(screen.getByRole('button', { name: 'All' })).toHaveAttribute('aria-pressed', 'true');
    expect(runListParams().at(-1)?.has('status')).toBe(false);
  });

  it('goes back to the first page when the filter changes', async () => {
    const user = userEvent.setup();
    stubApi({ 'GET /api/v1/runs': page([run({ id: 'r1', status: 'completed' })], 45) });
    renderRuns();
    await screen.findAllByRole('listitem');

    await user.click(screen.getByRole('button', { name: 'Next page' }));
    await waitFor(() => expect(runListParams().at(-1)?.get('page')).toBe('1'));

    await user.click(screen.getByRole('button', { name: 'Failed' }));
    await waitFor(() => expect(runListParams().at(-1)?.get('status')).toBe('error'));
    expect(runListParams().at(-1)?.get('page')).toBe('0');
  });

  it('shows a cancelling run under All with the running tone', async () => {
    const cancelling: MemberRunResponse = {
      id: 'r1',
      workflowId: 'wf-dub',
      workflowName: 'Vietnamese Dub',
      status: 'cancelling',
      startedAt: '2026-10-19T09:00:00Z',
    };
    stubApi({ 'GET /api/v1/runs': page([cancelling]) });
    renderRuns();

    const [row] = await screen.findAllByRole('listitem');
    const pill = within(row as HTMLElement).getByText('Running');
    expect(pill).toHaveAttribute('data-tone', 'running');
  });

  it('offers Retry when the list fails to load, and Retry asks again', async () => {
    const user = userEvent.setup();
    let calls = 0;
    stubApi({
      'GET /api/v1/runs': () => {
        calls += 1;
        return calls === 1
          ? { status: 500, body: { status: 500, detail: 'boom' } }
          : page([run({ id: 'r1', status: 'completed' })]);
      },
    });
    renderRuns();

    expect(await screen.findByRole('alert')).toHaveTextContent("Couldn't load your runs. Try again.");
    await user.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findAllByRole('listitem')).toHaveLength(1);
    expect(calls).toBe(2);
  });

  it('pages forward and back with Next and Previous', async () => {
    const user = userEvent.setup();
    stubApi({
      'GET /api/v1/runs': () =>
        runListParams().at(-1)?.get('page') === '1'
          ? page([run({ id: 'r21', status: 'completed' })], 25, 1)
          : page([run({ id: 'r1', status: 'completed' })], 25, 0),
    });
    renderRuns();
    await screen.findAllByRole('listitem');
    expect(runListParams()[0]?.get('page')).toBe('0');
    expect(screen.getByRole('button', { name: 'Previous page' })).toBeDisabled();

    await user.click(screen.getByRole('button', { name: 'Next page' }));
    await waitFor(() => expect(runListParams().at(-1)?.get('page')).toBe('1'));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Next page' })).toBeDisabled());

    await user.click(screen.getByRole('button', { name: 'Previous page' }));
    await waitFor(() => expect(runListParams().at(-1)?.get('page')).toBe('0'));
  });
});
