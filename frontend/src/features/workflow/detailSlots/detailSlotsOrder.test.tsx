import { setToken, type WorkflowResponse } from '@flow-cortex/api-client';
import { screen } from '@testing-library/react';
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

  it('puts Bookmark before Fork in the header and Schedule, Batch, Versions, Reviews after the start form', async () => {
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
    const schedule = await screen.findByRole('region', { name: 'Run on a schedule' });
    const batch = container.querySelector('.batch-entry');
    const versions = container.querySelector('.wf-versions');
    expect(batch).not.toBeNull();
    expect(versions).not.toBeNull();
    expect(before(startForm, schedule)).toBe(true);
    expect(before(schedule, batch as Element)).toBe(true);
    expect(before(batch as Element, versions as Element)).toBe(true);
    const reviews = screen.getByRole('region', { name: 'Reviews' });
    expect(before(versions as Element, reviews)).toBe(true);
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
