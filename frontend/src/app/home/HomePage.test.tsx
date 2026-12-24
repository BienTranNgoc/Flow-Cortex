import {
  setToken,
  type RunHistoryRowResponse,
  type WorkflowResponse,
  type WorkflowStepResponse,
} from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { AD_VIDEO_MC_WORKFLOW_ID } from '../../features/workflow/ad-video/adVideoSchemas';
import { renderRoute, stubApi, type FakeReply } from '../../test/fakeApi';
import { HomePage } from './HomePage';

const ME = { id: 'u1', email: 'member1@flowcortex.dev', name: 'Member One', role: 'MEMBER' };

function workflow(
  id: string,
  name: string,
  steps: WorkflowStepResponse[],
  overrides: Partial<WorkflowResponse> = {},
): WorkflowResponse {
  return {
    id,
    name,
    visibility: 'public',
    available: true,
    allowFork: false,
    generateInsight: false,
    forkCount: 0,
    bookmarked: false,
    owned: false,
    startInput: 'text',
    inputFields: [],
    steps,
    ...overrides,
  };
}

function runRow(
  id: string,
  workflowId: string,
  workflowName: string,
  status: RunHistoryRowResponse['status'],
  title?: string,
): RunHistoryRowResponse {
  return {
    id,
    workflowId,
    workflowName,
    ...(title !== undefined ? { title } : {}),
    status,
    favorite: false,
    startedAt: '2026-12-20T11:52:00Z',
  };
}

const DOUYIN_STEPS: WorkflowStepResponse[] = [
  { id: 'a-1', stepOrder: 1, name: 'echo_input', type: 'echo', mode: 'inline' },
  {
    id: 'a-2',
    stepOrder: 2,
    name: 'approval_checkpoint',
    type: 'APPROVAL_CHECKPOINT',
    mode: 'inline',
  },
  { id: 'a-3', stepOrder: 3, name: 'echo_output', type: 'echo', mode: 'inline' },
];

describe('HomePage — Studio Launchpad', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  function renderHome() {
    return renderRoute(
      '/',
      '/',
      <HomePage />,
      <>
        <Route path="/workflows/:id" element={<p>Detail page</p>} />
        <Route path="/chat/:id" element={<p>Chat thread page</p>} />
      </>,
    );
  }

  it('greets a member by name and offers the primary workflow CTA', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: { ...ME, name: 'Lan Phạm' } },
      'GET /api/v1/workflows': { status: 200, body: [] },
      'GET /api/v1/runs/tray': { status: 200, body: { active: [], recent: [] } },
    });

    const { container } = renderHome();

    expect(await screen.findByRole('heading', { level: 1, name: /Lan Phạm/ })).toBeInTheDocument();
    const start = screen.getByRole('link', { name: 'Start a workflow' });
    expect(start).toHaveAttribute('href', '/workflows');
    expect(start).toHaveClass('cortex-btn--primary');
    expect(container.querySelector('main')).toBeNull();
  });

  it('greets a member without a name with the nameless greeting', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: { ...ME, name: undefined } },
      'GET /api/v1/workflows': { status: 200, body: [] },
      'GET /api/v1/runs/tray': { status: 200, body: { active: [], recent: [] } },
    });

    renderHome();

    const heading = await screen.findByRole('heading', { level: 1 });
    expect(heading).toHaveTextContent(/^Hello, what do you want to make today\?$/);
  });

  it('renders live active runs in the Needs your attention box and Continue recent work section', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': {
        status: 200,
        body: [workflow('ad-video-main', 'Ad Video', DOUYIN_STEPS)],
      },
      'GET /api/v1/runs/tray': {
        status: 200,
        body: {
          active: [
            runRow('run-review-1', 'ad-video-main', 'Ad Video', 'waiting_approval', 'Ad Video #3'),
            runRow('run-live-2', 'wf-dub', 'Douyin Video Repurpose', 'running'),
          ],
          recent: [runRow('run-done-3', 'wf-cv', 'CV Checker', 'completed')],
        },
      },
    });

    renderHome();

    const attention = await screen.findByRole('complementary', { name: 'Needs your attention' });
    const reviewLink = within(attention).getByRole('link', { name: /Ad Video #3/ });
    expect(reviewLink).toHaveAttribute('href', '/runs/run-review-1');
    expect(within(attention).getByRole('link', { name: /Douyin Video Repurpose/ })).toHaveAttribute(
      'href',
      '/runs/run-live-2',
    );

    expect(screen.getByRole('heading', { name: 'Continue recent work' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Review checkpoint now/ })).toHaveAttribute(
      'href',
      '/runs/run-review-1',
    );
    expect(screen.getByRole('link', { name: /View & download output/ })).toHaveAttribute(
      'href',
      '/runs/run-done-3',
    );
  });

  it('switches between Featured, Recently used, and Saved workflow tabs', async () => {
    const user = userEvent.setup();
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': {
        status: 200,
        body: [
          workflow('wf-ad', 'Ad Video', DOUYIN_STEPS, { bookmarked: true }),
          workflow('wf-dub', 'Douyin Video Repurpose', DOUYIN_STEPS),
        ],
      },
      'GET /api/v1/runs/tray': {
        status: 200,
        body: {
          active: [],
          recent: [runRow('run-1', 'wf-dub', 'Douyin Video Repurpose', 'completed')],
        },
      },
    });

    renderHome();

    const workflows = within(await screen.findByRole('region', { name: 'Featured workflows' }));
    expect(workflows.getByRole('button', { name: 'Featured' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    expect(workflows.getByRole('heading', { name: 'CV Checker' })).toBeInTheDocument();
    expect(workflows.getByRole('heading', { name: 'Ad Video' })).toBeInTheDocument();
    const adVideo = within(workflows.getByRole('link', { name: 'Open Ad Video' }));
    expect(adVideo.getByText('Featured')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Recently used' }));
    expect(workflows.getByRole('heading', { name: 'Douyin Video Repurpose' })).toBeInTheDocument();
    expect(workflows.queryByRole('heading', { name: 'Ad Video' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Saved' }));
    expect(workflows.getByRole('heading', { name: 'Ad Video' })).toBeInTheDocument();
    expect(
      workflows.queryByRole('heading', { name: 'Douyin Video Repurpose' }),
    ).not.toBeInTheDocument();
  });

  it('hides the secondary MC ad-video workflow and respects adVideoEnabled capability', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/capabilities': {
        status: 200,
        body: { mediaEnabled: true, adVideoEnabled: false, adVideoWorkflowId: 'ad-video-main' },
      },
      'GET /api/v1/workflows': {
        status: 200,
        body: [
          workflow('ad-video-main', 'Ad Video', DOUYIN_STEPS),
          workflow(AD_VIDEO_MC_WORKFLOW_ID, 'Ad Video MC', DOUYIN_STEPS),
          workflow('wf-b', 'Echo Demo', DOUYIN_STEPS),
        ],
      },
      'GET /api/v1/runs/tray': { status: 200, body: { active: [], recent: [] } },
    });

    renderHome();

    expect(await screen.findByRole('heading', { name: 'Echo Demo' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Ad Video' })).not.toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Ad Video MC' })).not.toBeInTheDocument();
  });

  it('links CV Checker card to /check-cv and API workflows to /workflows/:id', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': {
        status: 200,
        body: [workflow('wf-check', 'Check a video file', [])],
      },
      'GET /api/v1/runs/tray': { status: 200, body: { active: [], recent: [] } },
    });

    renderHome();

    expect(await screen.findByRole('link', { name: 'Open CV Checker' })).toHaveAttribute(
      'href',
      '/check-cv',
    );
    expect(screen.getByRole('link', { name: 'Open Check a video file' })).toHaveAttribute(
      'href',
      '/workflows/wf-check',
    );
  });

  it('hides duplicate seeded CV Checker (Evaluate & Recommend Jobs) card on Featured tab', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': {
        status: 200,
        body: [
          workflow('wf-cv', 'CV Checker (Evaluate & Recommend Jobs)', []),
          workflow('wf-check', 'Check a video file', []),
        ],
      },
      'GET /api/v1/runs/tray': { status: 200, body: { active: [], recent: [] } },
    });

    renderHome();

    expect(await screen.findAllByRole('link', { name: 'Open CV Checker' })).toHaveLength(1);
    expect(screen.queryByText('CV Checker (Evaluate & Recommend Jobs)')).not.toBeInTheDocument();
  });

  it('shows a retry block when /me or /workflows fails', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': {
        status: 503,
        body: { status: 503, detail: 'Workflows are paused for maintenance.' },
      },
      'GET /api/v1/runs/tray': { status: 200, body: { active: [], recent: [] } },
    });

    renderHome();

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Workflows are paused for maintenance.');
  });

  it('keeps the CV Checker card when the account has no workflows', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': { status: 200, body: [] },
      'GET /api/v1/runs/tray': { status: 200, body: { active: [], recent: [] } },
    });

    renderHome();

    expect(await screen.findByRole('link', { name: 'Open CV Checker' })).toHaveAttribute(
      'href',
      '/check-cv',
    );
    expect(screen.queryByText('There are no workflows yet.')).not.toBeInTheDocument();
  });

  it('separates loading and failed runs from an empty run history and can retry', async () => {
    let finishFirstRequest!: (reply: FakeReply) => void;
    const firstReply = new Promise<FakeReply>((resolve) => {
      finishFirstRequest = resolve;
    });
    const nextReply = vi
      .fn()
      .mockReturnValueOnce(firstReply)
      .mockReturnValue({ status: 200, body: { active: [], recent: [] } });
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': { status: 200, body: [] },
      'GET /api/v1/runs/tray': nextReply,
    });

    renderHome();

    const attention = within(
      await screen.findByRole('complementary', { name: 'Needs your attention' }),
    );
    const recent = within(screen.getByRole('region', { name: 'Continue recent work' }));
    expect(attention.getByRole('status')).toHaveAttribute('aria-busy', 'true');
    expect(recent.getByRole('status')).toHaveAttribute('aria-busy', 'true');

    finishFirstRequest({ status: 503 });
    expect(await attention.findByRole('alert')).toHaveTextContent('Could not load your runs.');
    expect(recent.getByRole('alert')).toHaveTextContent('Could not load your runs.');
    expect(attention.queryByText(/No active runs/)).not.toBeInTheDocument();
    expect(recent.queryByText(/No recent runs yet/)).not.toBeInTheDocument();

    await userEvent.click(attention.getByRole('button', { name: 'Try again' }));

    expect(await attention.findByText(/No active runs/)).toBeInTheDocument();
    expect(recent.getByText(/No recent runs yet/)).toBeInTheDocument();
  });

  it('shows the Agents / Tools switch and submits an inline chat prompt when chat feature is enabled', async () => {
    const user = userEvent.setup();
    stubApi({
      'GET /api/v1/features': { status: 200, body: { chat: true, drive: true, schedules: true } },
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': { status: 200, body: [] },
      'GET /api/v1/runs/tray': { status: 200, body: { active: [], recent: [] } },
      'POST /api/v1/chat/conversations': {
        status: 201,
        body: { id: 'conv-42', title: 'New chat' },
      },
    });

    renderHome();

    const agentsBtn = await screen.findByRole('button', { name: 'Agents' });
    const toolsBtn = screen.getByRole('button', { name: 'Tools' });
    expect(agentsBtn).toHaveAttribute('aria-pressed', 'true');
    expect(toolsBtn).toHaveAttribute('aria-pressed', 'false');
    expect(screen.queryByRole('link', { name: 'Start a workflow' })).not.toBeInTheDocument();

    const input = screen.getByRole('textbox', { name: 'Message' });
    await user.type(input, 'Build an ad video for my coffee mug');
    await user.click(screen.getByRole('button', { name: 'Send' }));

    expect(await screen.findByText('Chat thread page')).toBeInTheDocument();
  });

  it('switches to the Tools panel with category tabs and renders the Showcase section', async () => {
    const user = userEvent.setup();
    stubApi({
      'GET /api/v1/features': { status: 200, body: { chat: true, drive: true, schedules: false } },
      'GET /api/v1/auth/me': { status: 200, body: ME },
      'GET /api/v1/workflows': {
        status: 200,
        body: [workflow('ad-video-main', 'Ad Video', DOUYIN_STEPS)],
      },
      'GET /api/v1/runs/tray': { status: 200, body: { active: [], recent: [] } },
    });

    renderHome();

    const showcase = within(await screen.findByTestId('home-section-showcase'));
    expect(showcase.getByRole('heading', { name: 'Start right away' })).toBeInTheDocument();
    expect(showcase.getByRole('link', { name: /CV Checker/ })).toHaveAttribute('href', '/check-cv');
    expect(showcase.getByRole('link', { name: /Ad Video/ })).toHaveAttribute(
      'href',
      '/workflows/ad-video-main',
    );

    await user.click(screen.getByRole('button', { name: 'Tools' }));

    const toolsView = within(screen.getByTestId('home-tools-view'));
    const allTab = toolsView.getByRole('tab', { name: 'All' });
    expect(allTab).toHaveAttribute('aria-selected', 'true');
    expect(toolsView.getByRole('link', { name: /Library/ })).toHaveAttribute('href', '/assets');
    expect(toolsView.queryByRole('link', { name: /Drive/ })).not.toBeInTheDocument();
    expect(toolsView.queryByRole('link', { name: /Schedules/ })).not.toBeInTheDocument();

    allTab.focus();
    await user.keyboard('{ArrowRight}');
    expect(toolsView.getByRole('tab', { name: 'Create' })).toHaveAttribute('aria-selected', 'true');
    expect(toolsView.queryByRole('link', { name: /Library/ })).not.toBeInTheDocument();
  });
});
