import { setToken, type WorkflowResponse } from '@flow-cortex/api-client';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, settled, stubApi } from '../../../test/fakeApi';
import { WorkflowDetailPage } from '../WorkflowDetailPage';

// No slot is mocked here: the real children of both slots render in the order the slots promise.

const OTHERS: WorkflowResponse = {
  id: 'w1',
  name: 'Echo Demo',
  visibility: 'public',
  available: true,
  allowFork: true,
  generateInsight: false,
  owned: false,
  bookmarked: false,
  forkCount: 0,
  startInput: 'text',
  inputFields: [],
  steps: [{ id: 'ws1', stepOrder: 1, name: 'Echo', type: 'echo', mode: 'inline' }],
};

function before(first: Element, second: Element) {
  return Boolean(first.compareDocumentPosition(second) & Node.DOCUMENT_POSITION_FOLLOWING);
}

describe('WorkflowDetailPage slot children', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('puts Bookmark before Fork in the header and organizes after-start slots into sub-tabs', async () => {
    const user = userEvent.setup();
    stubApi({
      'GET /api/v1/workflows/w1': { status: 200, body: OTHERS },
      'GET /api/v1/capabilities': {
        status: 200,
        body: { mediaEnabled: true, adVideoEnabled: false },
      },
      'GET /api/v1/features': { status: 200, body: { schedules: true } },
    });
    const { queryClient, container } = renderRoute(
      '/workflows/:id',
      '/workflows/w1',
      <WorkflowDetailPage />,
    );
    await settled(queryClient);

    const bookmark = await screen.findByRole('button', { name: /save/i, pressed: false });
    const fork = screen.getByRole('button', { name: 'Fork' });
    expect(before(bookmark, fork)).toBe(true);

    const startForm = screen.getByRole('form');
    const reviews = screen.getByRole('region', { name: 'Reviews' });
    expect(before(startForm, reviews)).toBe(true);

    await user.click(screen.getByRole('tab', { name: 'Automation & Batches' }));
    const schedule = await screen.findByRole('region', { name: 'Run on a schedule' });
    const batch = container.querySelector('.batch-entry');
    expect(batch).not.toBeNull();
    expect(before(startForm, schedule)).toBe(true);
    expect(before(schedule, batch as Element)).toBe(true);

    await user.click(screen.getByRole('tab', { name: 'Versions & Data' }));
    const versions = container.querySelector('.wf-versions');
    expect(versions).not.toBeNull();
    expect(before(startForm, versions as Element)).toBe(true);
  });

  it('mounts a tab when it is first opened and keeps what was typed in it', async () => {
    const user = userEvent.setup();
    stubApi({
      'GET /api/v1/workflows/w1': { status: 200, body: OTHERS },
      'GET /api/v1/capabilities': {
        status: 200,
        body: { mediaEnabled: true, adVideoEnabled: false },
      },
      'GET /api/v1/features': { status: 200, body: { schedules: true } },
    });
    const { queryClient, container } = renderRoute(
      '/workflows/:id',
      '/workflows/w1',
      <WorkflowDetailPage />,
    );
    await settled(queryClient);
    const automation = await screen.findByRole('tab', { name: 'Automation & Batches' });
    expect(container.querySelector('.batch-entry')).toBeNull();

    await user.click(automation);
    await user.type(await screen.findByLabelText('Input for each run (optional)'), 'daily news');
    await user.click(screen.getByRole('tab', { name: 'Overview & Reviews' }));
    expect(screen.getByLabelText('Input for each run (optional)')).not.toBeVisible();
    expect(container.querySelector('.wf-versions')).toBeNull();

    await user.click(automation);
    const input = screen.getByLabelText('Input for each run (optional)');
    expect(input).toBeVisible();
    expect(input).toHaveValue('daily news');
    const unopened = screen.getByRole('tab', { name: 'Versions & Data' });
    expect(document.getElementById(unopened.getAttribute('aria-controls')!)).not.toBeNull();
  });

  it('moves between the tabs with the arrow keys, around both ends', async () => {
    const user = userEvent.setup();
    stubApi({
      'GET /api/v1/workflows/w1': { status: 200, body: OTHERS },
      'GET /api/v1/capabilities': {
        status: 200,
        body: { mediaEnabled: true, adVideoEnabled: false },
      },
      'GET /api/v1/features': { status: 200, body: { schedules: true } },
    });
    const { queryClient } = renderRoute('/workflows/:id', '/workflows/w1', <WorkflowDetailPage />);
    await settled(queryClient);
    const overview = await screen.findByRole('tab', { name: 'Overview & Reviews' });

    await user.click(overview);
    await user.keyboard('{ArrowLeft}');
    const versions = screen.getByRole('tab', { name: 'Versions & Data' });
    expect(versions).toHaveFocus();
    expect(versions).toHaveAttribute('aria-selected', 'true');

    await user.keyboard('{ArrowRight}');
    expect(overview).toHaveFocus();
    expect(overview).toHaveAttribute('aria-selected', 'true');
  });

  it('puts the owner Edit link before Bookmark in the header', async () => {
    stubApi({
      'GET /api/v1/workflows/w1': { status: 200, body: { ...OTHERS, owned: true } },
      'GET /api/v1/capabilities': {
        status: 200,
        body: { mediaEnabled: true, adVideoEnabled: false },
      },
      'GET /api/v1/features': { status: 200, body: { schedules: true } },
    });
    const { queryClient } = renderRoute('/workflows/:id', '/workflows/w1', <WorkflowDetailPage />);
    await settled(queryClient);

    const edit = await screen.findByRole('link', { name: 'Edit workflow' });
    const bookmark = await screen.findByRole('button', { name: /save/i, pressed: false });
    expect(before(edit, bookmark)).toBe(true);
  });
});
