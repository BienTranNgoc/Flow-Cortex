import { setToken, type WorkflowResponse } from '@flow-cortex/api-client';
import { act, cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import i18n from '../../lib/i18n';
import { renderRoute, stubApi, type FakeReply } from '../../test/fakeApi';
import { WorkflowsListPage } from './WorkflowsListPage';

const AD_VIDEO_ID = 'pv';

const CHECK: WorkflowResponse = {
  id: 'w1',
  name: 'Check a video file',
  visibility: 'private',
  owned: true,
  available: true,
  allowFork: false,
  generateInsight: false,
  forkCount: 0,
  bookmarked: false,
  startInput: 'text',
  inputFields: [],
  steps: [],
};

const AD_VIDEO: WorkflowResponse = {
  id: AD_VIDEO_ID,
  name: 'Ad Video',
  visibility: 'public',
  owned: false,
  available: true,
  allowFork: false,
  generateInsight: false,
  forkCount: 0,
  bookmarked: false,
  startInput: 'text',
  inputFields: [],
  steps: [],
};

const DOUYIN: WorkflowResponse = {
  id: 'douyin',
  name: 'Douyin Video Repurpose',
  visibility: 'public',
  owned: false,
  available: true,
  allowFork: false,
  generateInsight: false,
  forkCount: 0,
  bookmarked: false,
  startInput: 'text',
  inputFields: [],
  steps: [
    { id: 's1', stepOrder: 1, name: 'echo_input', type: 'echo', mode: 'inline' },
    { id: 's2', stepOrder: 2, name: 'approval_checkpoint', type: 'APPROVAL_CHECKPOINT', mode: 'inline' },
  ],
};

const ECHO: WorkflowResponse = {
  id: 'echo',
  name: 'Echo Demo (all steps succeed)',
  visibility: 'private',
  owned: true,
  available: true,
  allowFork: false,
  generateInsight: false,
  forkCount: 0,
  bookmarked: false,
  startInput: 'text',
  inputFields: [],
  steps: [{ id: 's3', stepOrder: 1, name: 'Echo', type: 'echo', mode: 'inline' }],
};

const FAIL: WorkflowResponse = {
  id: 'fail',
  name: 'Failing Demo (deliberate)',
  visibility: 'private',
  owned: true,
  available: true,
  allowFork: false,
  generateInsight: false,
  forkCount: 0,
  bookmarked: false,
  startInput: 'text',
  inputFields: [],
  steps: [{ id: 's4', stepOrder: 1, name: 'throw', type: 'fail', mode: 'inline' }],
};

/** A workflow the member published: public, yet still theirs. */
const PUBLISHED_BY_ME: WorkflowResponse = {
  id: 'published',
  name: 'My published workflow',
  visibility: 'public',
  owned: true,
  available: true,
  allowFork: true,
  generateInsight: false,
  forkCount: 2,
  bookmarked: false,
  startInput: 'text',
  inputFields: [],
  steps: [],
};

function capabilities(adVideoEnabled: boolean): FakeReply {
  return {
    status: 200,
    body: { mediaEnabled: true, adVideoEnabled, adVideoWorkflowId: AD_VIDEO_ID },
  };
}

const ME = {
  id: 'u1',
  email: 'member1@flowcortex.dev',
  name: 'Member One',
  role: 'MEMBER',
} as const;

describe('WorkflowsListPage', () => {
  beforeEach(() => {
    setToken('t', false);
  });
  afterEach(() => {
    // Unmount first: clearing the token would re-render the mounted page outside act.
    cleanup();
    setToken(null);
  });

  it('hides the workflow the capabilities name as Ad Video when its flag is off', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': { status: 200, body: [CHECK, AD_VIDEO] },
      'GET /api/v1/capabilities': capabilities(false),
    });
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

    expect(await screen.findByText('Check a video file')).toBeInTheDocument();
    expect(screen.queryByText('Ad Video')).not.toBeInTheDocument();
  });

  it('never shows a switched-off Ad Video entry while the capabilities are loading', async () => {
    let answer: (reply: FakeReply) => void = () => {};
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': { status: 200, body: [CHECK, AD_VIDEO] },
      'GET /api/v1/capabilities': () => new Promise<FakeReply>((resolve) => (answer = resolve)),
    });
    const { queryClient } = renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

    await waitFor(() => expect(queryClient.isFetching()).toBe(1));
    await act(() => new Promise((resolve) => setTimeout(resolve, 20)));
    expect(screen.queryByText('Ad Video')).not.toBeInTheDocument();

    answer(capabilities(false));
    expect(await screen.findByText('Check a video file')).toBeInTheDocument();
    expect(screen.queryByText('Ad Video')).not.toBeInTheDocument();
  });

  it('shows the Ad Video entry when the capabilities flag is on', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': { status: 200, body: [CHECK, AD_VIDEO] },
      'GET /api/v1/capabilities': capabilities(true),
    });
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

    expect(await screen.findByText('Ad Video')).toBeInTheDocument();
    expect(screen.getByText('Check a video file')).toBeInTheDocument();
  });

  it('renders a table with status pills, owner, step count, and run actions', async () => {
    const user = userEvent.setup();
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': { status: 200, body: [DOUYIN, ECHO, FAIL, AD_VIDEO] },
      'GET /api/v1/capabilities': capabilities(true),
    });
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

    expect(await screen.findByRole('heading', { name: 'Workflows' })).toBeInTheDocument();
    expect(screen.getByPlaceholderText(/Search workflows/i)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'List layout' }));

    // Table header columns from the spec.
    const table = await screen.findByRole('region', { name: /workflows table/i });
    expect(table).toHaveAttribute('tabindex', '0');
    expect(withinTable(table, 'Name')).toBeInTheDocument();
    expect(withinTable(table, 'Status')).toBeInTheDocument();
    expect(withinTable(table, 'Owner')).toBeInTheDocument();
    expect(withinTable(table, 'Steps')).toBeInTheDocument();
    expect(withinTable(table, 'Actions')).toBeInTheDocument();
    expect(screen.queryByText('Last run')).not.toBeInTheDocument();
    expect(screen.getAllByText('Shared team')).toHaveLength(2);
    expect(screen.getAllByText('You')).toHaveLength(2);

    // Status pills come from the steps: a definition has no active/failed run state.
    expect(screen.getByText('Review required')).toBeInTheDocument();
    expect(screen.getByText('Demo: failure')).toBeInTheDocument();
    expect(screen.getAllByText('Ready')).toHaveLength(2);
    expect(screen.queryByText('Active')).not.toBeInTheDocument();
    expect(screen.queryByText('Inactive')).not.toBeInTheDocument();
    expect(screen.queryByText('Failed')).not.toBeInTheDocument();
  });

  it('uses the singular for one workflow and one step', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': { status: 200, body: [ECHO] },
      'GET /api/v1/capabilities': capabilities(true),
    });
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

    expect(await screen.findByText('Showing 1 of 1 workflow')).toBeInTheDocument();
    expect(screen.getAllByText('1 step').length).toBeGreaterThan(0);
  });

  it('keeps only the workflows whose name matches the search', async () => {
    const user = userEvent.setup();
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': { status: 200, body: [DOUYIN, ECHO, FAIL] },
      'GET /api/v1/capabilities': capabilities(true),
    });
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

    expect(await screen.findByText('Echo Demo (all steps succeed)')).toBeInTheDocument();
    await user.type(screen.getByPlaceholderText('Search workflows...'), 'douyin');

    expect(screen.getByText('Douyin Video Repurpose')).toBeInTheDocument();
    expect(screen.queryByText('Echo Demo (all steps succeed)')).not.toBeInTheDocument();
    expect(screen.queryByText('Failing Demo (deliberate)')).not.toBeInTheDocument();
    expect(screen.getByText('Showing 1 of 3 workflows')).toBeInTheDocument();
  });

  it('greets the member by name and offers no control the API cannot back', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': { status: 200, body: [DOUYIN, ECHO] },
      'GET /api/v1/capabilities': capabilities(true),
    });
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

    expect(await screen.findByText('Echo Demo (all steps succeed)')).toBeInTheDocument();
    const welcome = screen.getByText(/Welcome back/);
    await waitFor(() => expect(within(welcome).getByText('Member')).toBeInTheDocument());
    expect(welcome).not.toHaveTextContent('Demo');

    expect(screen.queryByRole('button', { name: 'Import' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Create Workflow/ })).not.toBeInTheDocument();
    expect(screen.queryByText('Filter:')).not.toBeInTheDocument();
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /More actions/ })).not.toBeInTheDocument();
    expect(screen.queryByText(/Page 1 of 1/)).not.toBeInTheDocument();
    expect(screen.getByText('Showing 2 of 2 workflows')).toBeInTheDocument();
  });

  it('runs a workflow by opening its start page, in both layouts', async () => {
    const user = userEvent.setup();
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': { status: 200, body: [ECHO] },
      'GET /api/v1/capabilities': capabilities(true),
    });
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

    const run = await screen.findByRole('link', { name: 'Run Echo Demo (all steps succeed)' });
    expect(run).toHaveAttribute('href', '/workflows/echo');

    await user.click(screen.getByRole('button', { name: 'List layout' }));

    expect(screen.getByRole('link', { name: 'Run Echo Demo (all steps succeed)' })).toHaveAttribute(
      'href',
      '/workflows/echo',
    );
  });

  it('scopes the list with pressed toggle buttons instead of tabs', async () => {
    const user = userEvent.setup();
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': { status: 200, body: [DOUYIN, ECHO] },
      'GET /api/v1/capabilities': capabilities(true),
    });
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

    expect(await screen.findByText('Echo Demo (all steps succeed)')).toBeInTheDocument();
    expect(screen.queryByRole('tablist')).not.toBeInTheDocument();
    const scope = screen.getByRole('group', { name: 'Scope' });
    const mine = within(scope).getByRole('button', { name: 'Mine' });
    expect(mine).toHaveAttribute('aria-pressed', 'false');

    await user.click(mine);

    expect(mine).toHaveAttribute('aria-pressed', 'true');
    expect(within(scope).getByRole('button', { name: 'All' })).toHaveAttribute('aria-pressed', 'false');
    expect(screen.queryByText('Douyin Video Repurpose')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Grid layout' })).toHaveAttribute('aria-pressed', 'true');
  });

  it('counts a public workflow the member owns as theirs, in the owner cell and the Mine scope', async () => {
    const user = userEvent.setup();
    stubAndRender([PUBLISHED_BY_ME, DOUYIN]);

    const row = (await screen.findByText('My published workflow')).closest('li, tr');
    expect(row).not.toBeNull();
    expect(within(row as HTMLElement).getByText('You')).toBeInTheDocument();
    expect(within(row as HTMLElement).queryByText('Shared team')).not.toBeInTheDocument();

    const scope = screen.getByRole('group', { name: 'Scope' });
    await user.click(within(scope).getByRole('button', { name: 'Mine' }));
    expect(screen.getByText('My published workflow')).toBeInTheDocument();
    expect(screen.queryByText('Douyin Video Repurpose')).not.toBeInTheDocument();

    await user.click(within(scope).getByRole('button', { name: 'Shared' }));
    expect(screen.queryByText('My published workflow')).not.toBeInTheDocument();
    expect(screen.getByText('Douyin Video Repurpose')).toBeInTheDocument();
  });

  it('opens with the shared heading block and leaves the main landmark to the shell', async () => {
    const { container } = stubAndRender([DOUYIN]);

    expect(await screen.findByRole('heading', { level: 1, name: 'Workflows' })).toBeInTheDocument();
    expect(container.querySelector('main')).toBeNull();
    expect(container.querySelector('.page-heading h1')).not.toBeNull();
  });

  it('marks the list busy with card placeholders until the workflows arrive', async () => {
    let answer: (reply: FakeReply) => void = () => {};
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': () => new Promise<FakeReply>((resolve) => (answer = resolve)),
      'GET /api/v1/capabilities': capabilities(true),
    });
    const { container } = renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

    await waitFor(() => expect(container.querySelector('[aria-busy="true"]')).not.toBeNull());
    expect(container.querySelectorAll('.skeleton-card').length).toBeGreaterThan(0);

    answer({ status: 200, body: [DOUYIN] });
    expect(await screen.findByText('Douyin Video Repurpose')).toBeInTheDocument();
    expect(container.querySelector('[aria-busy="true"]')).toBeNull();
    expect(container.querySelector('.skeleton-card')).toBeNull();
  });

  it('shows an inline error with Retry, and lists the workflows after the retry succeeds', async () => {
    const user = userEvent.setup();
    let workflowCalls = 0;
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': () => {
        workflowCalls += 1;
        return workflowCalls === 1
          ? { status: 503, body: { status: 503 } }
          : { status: 200, body: [DOUYIN, ECHO, FAIL] };
      },
      'GET /api/v1/workflow-examples': { status: 200, body: [] },
      'GET /api/v1/capabilities': capabilities(true),
    });
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Could not load workflows.');
    await user.click(within(alert).getByRole('button', { name: 'Retry' }));

    expect(await screen.findByText('Douyin Video Repurpose')).toBeInTheDocument();
    expect(screen.getByText('Echo Demo (all steps succeed)')).toBeInTheDocument();
    expect(screen.getByText('Failing Demo (deliberate)')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(workflowCalls).toBe(2);
  });

  it('shows the server detail in the inline error when the request fails with one', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': {
        status: 503,
        body: { status: 503, detail: 'Workflows are paused for maintenance.' },
      },
      'GET /api/v1/workflow-examples': { status: 200, body: [] },
      'GET /api/v1/capabilities': capabilities(true),
    });
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Workflows are paused for maintenance.');
    expect(alert).not.toHaveTextContent('Could not load workflows.');
    expect(within(alert).getByRole('button', { name: 'Retry' })).toBeInTheDocument();
  });

  it('says nothing matches a search and clears it with one action', async () => {
    const user = userEvent.setup();
    stubAndRender([DOUYIN, ECHO, FAIL]);

    await screen.findByText('Echo Demo (all steps succeed)');
    const search = screen.getByPlaceholderText('Search workflows...');
    await user.type(search, 'zzz');

    expect(screen.getByText('No workflow matches your search.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));

    expect(search).toHaveValue('');
    expect(screen.getByText('Douyin Video Repurpose')).toBeInTheDocument();
    expect(screen.getByText('Echo Demo (all steps succeed)')).toBeInTheDocument();
    expect(screen.getByText('Failing Demo (deliberate)')).toBeInTheDocument();
  });

  it('points an account with no workflows at the guide', async () => {
    stubAndRender([]);

    expect(await screen.findByText('There are no workflows yet.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Read the guide' })).toHaveAttribute('href', '/docs/guides');
    expect(screen.queryByRole('button', { name: 'Clear filters' })).not.toBeInTheDocument();
  });

  it('paints each owner avatar from a tone token, not an inline colour', async () => {
    const { container } = stubAndRender([DOUYIN, ECHO]);

    await screen.findByText('Echo Demo (all steps succeed)');
    const avatars = container.querySelectorAll<HTMLElement>('.wf-list__owner-avatar');
    expect(avatars.length).toBeGreaterThan(0);
    for (const avatar of avatars) {
      expect(avatar.dataset.tone).toMatch(/^(blue|cyan|violet|amber|green|rose)$/);
      expect(avatar).not.toHaveAttribute('style');
    }
  });

  describe('in Vietnamese', () => {
    beforeEach(async () => {
      await i18n.changeLanguage('vi');
    });
    afterEach(async () => {
      // Unmount first: switching the language back would re-render the mounted page outside act.
      cleanup();
      await i18n.changeLanguage('en');
    });

    it('renders the heading, the table label and every column header', async () => {
      const user = userEvent.setup();
      stubApi({
        'GET /api/v1/auth/me': { status: 200, body: ME },
        'GET /api/v1/workflows': { status: 200, body: [DOUYIN, ECHO] },
        'GET /api/v1/capabilities': capabilities(true),
      });
      renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

      expect(await screen.findByRole('heading', { name: 'Quy trình' })).toBeInTheDocument();
      await user.click(screen.getByRole('button', { name: 'Bố cục danh sách' }));
      const table = await screen.findByRole('region', { name: 'Bảng quy trình' });
      for (const column of ['Tên', 'Trạng thái', 'Chủ sở hữu', 'Số bước', 'Thao tác']) {
        expect(withinTable(table, column)).toBeInTheDocument();
      }
      expect(screen.getByText('Đang hiển thị 2 trên 2 quy trình')).toBeInTheDocument();
    });
  });

  it('renames seeded CV Checker workflow to CV Checker and routes directly to /check-cv', async () => {
    const user = userEvent.setup();
    const seededCv: WorkflowResponse = {
      id: 'wf-cv',
      name: 'CV Checker (Evaluate & Recommend Jobs)',
      visibility: 'public',
      owned: false,
      available: true,
      allowFork: false,
      generateInsight: false,
      forkCount: 0,
      bookmarked: false,
      startInput: 'text',
      inputFields: [],
      steps: [
        { id: 's1', stepOrder: 1, name: 'Evaluate CV', type: 'evaluate_cv', mode: 'inline' },
        { id: 's2', stepOrder: 2, name: 'Recommend Jobs', type: 'recommend_jobs', mode: 'inline' },
      ],
    };
    stubAndRender([seededCv, ECHO]);

    // The page head links to /check-cv under the same name, so the name link is read inside the card or row.
    const gridRunLink = await screen.findByRole('link', { name: /Run CV Checker/i });
    expect(gridRunLink).toHaveAttribute('href', '/check-cv');
    const card = gridRunLink.closest('li') as HTMLElement;
    expect(within(card).getByRole('link', { name: 'CV Checker' })).toHaveAttribute('href', '/check-cv');
    expect(screen.queryByText('CV Checker (Evaluate & Recommend Jobs)')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /List view|Table|List/i }));
    const row = (await screen.findByRole('row', { name: /CV Checker/ })) as HTMLElement;
    expect(within(row).getByRole('link', { name: 'CV Checker' })).toHaveAttribute('href', '/check-cv');
    expect(within(row).getByRole('link', { name: /Run CV Checker/i })).toHaveAttribute('href', '/check-cv');
    expect(screen.getByRole('link', { name: 'Echo Demo (all steps succeed)' })).toHaveAttribute(
      'href',
      '/workflows/echo',
    );
  });
});

function stubAndRender(workflows: WorkflowResponse[]) {
  stubApi({
    'GET /api/v1/auth/me': { status: 200, body: ME },
    'GET /api/v1/workflows': { status: 200, body: workflows },
    'GET /api/v1/capabilities': capabilities(true),
  });
  return renderRoute('/workflows', '/workflows', <WorkflowsListPage />);
}

function withinTable(scope: HTMLElement, text: string): HTMLElement {
  const node = [...scope.querySelectorAll('th')].find((th) => th.textContent?.trim() === text);
  if (!node) throw new Error(`column ${text} not found`);
  return node as HTMLElement;
}
