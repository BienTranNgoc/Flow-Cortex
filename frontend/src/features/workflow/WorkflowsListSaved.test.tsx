import { setToken, type WorkflowResponse } from '@flow-cortex/api-client';
import { cleanup, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type FakeReply } from '../../test/fakeApi';
import { WorkflowsListPage } from './WorkflowsListPage';

function workflow(id: string, bookmarked: boolean): WorkflowResponse {
  return {
    id,
    name: `Flow ${id}`,
    visibility: 'private',
    owned: true,
    available: true,
    allowFork: false,
    forkCount: 0,
    generateInsight: false,
    bookmarked,
    startInput: 'text',
    inputFields: [],
    steps: [],
  };
}

const ME = {
  id: 'u1',
  email: 'member1@flowcortex.dev',
  name: 'Member One',
  role: 'MEMBER',
} as const;
const CAPABILITIES: FakeReply = {
  status: 200,
  body: { mediaEnabled: true, adVideoEnabled: true, adVideoWorkflowId: 'pv' },
};

function routes(list: () => WorkflowResponse[], extra: Record<string, () => FakeReply> = {}) {
  return {
    'GET /api/v1/auth/me': { status: 200, body: ME },
    'GET /api/v1/capabilities': CAPABILITIES,
    'GET /api/v1/workflows': () => ({ status: 200, body: list() }),
    ...extra,
  };
}

const FIVE = [
  workflow('a', true),
  workflow('b', false),
  workflow('c', true),
  workflow('d', false),
  workflow('e', false),
];

describe('WorkflowsListPage Saved only', () => {
  beforeEach(() => setToken('t', false));
  afterEach(() => {
    // Unmount first: clearing the token would re-render the mounted page outside act.
    cleanup();
    setToken(null);
  });

  it('keeps the 2 saved rows of 5', async () => {
    const user = userEvent.setup();
    stubApi(routes(() => FIVE));
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);
    expect(await screen.findByRole('link', { name: 'Flow e' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Saved only' }));

    expect(screen.getByRole('button', { name: 'Saved only' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    expect(screen.getByRole('link', { name: 'Flow a' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Flow c' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Flow b' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Flow d' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Flow e' })).not.toBeInTheDocument();
  });

  it('shows the saved empty state when nothing is saved', async () => {
    const user = userEvent.setup();
    stubApi(routes(() => [workflow('a', false), workflow('b', false)]));
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);
    await screen.findByRole('link', { name: 'Flow a' });

    await user.click(screen.getByRole('button', { name: 'Saved only' }));

    expect(screen.getByText('You have not saved any workflow yet.')).toBeInTheDocument();
  });

  it('sends no request when the toggle is pressed', async () => {
    const user = userEvent.setup();
    const calls = stubApi(routes(() => FIVE));
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);
    await screen.findByRole('link', { name: 'Flow a' });
    const before = calls.length;

    await user.click(screen.getByRole('button', { name: 'Saved only' }));
    await user.click(screen.getByRole('button', { name: 'Saved only' }));

    expect(calls).toHaveLength(before);
  });

  it('toggles with Enter and with Space', async () => {
    const user = userEvent.setup();
    stubApi(routes(() => FIVE));
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);
    await screen.findByRole('link', { name: 'Flow a' });
    const toggle = screen.getByRole('button', { name: 'Saved only' });

    toggle.focus();
    await user.keyboard('{Enter}');
    expect(toggle).toHaveAttribute('aria-pressed', 'true');
    await user.keyboard('{Enter}');
    expect(toggle).toHaveAttribute('aria-pressed', 'false');
    await user.keyboard(' ');
    expect(toggle).toHaveAttribute('aria-pressed', 'true');
  });

  it('moves focus to the list heading when the last saved row is unsaved', async () => {
    const user = userEvent.setup();
    let saved = true;
    stubApi(
      routes(() => [workflow('a', saved), workflow('b', false)], {
        'PUT /api/v1/workflows/a/bookmark': () => {
          saved = false;
          return { status: 200, body: { bookmarked: false } };
        },
      }),
    );
    renderRoute('/workflows', '/workflows', <WorkflowsListPage />);
    await screen.findByRole('link', { name: 'Flow a' });
    await user.click(screen.getByRole('button', { name: 'Saved only' }));

    await user.click(screen.getByRole('button', { name: 'Remove Flow a from saved' }));

    const heading = screen.getByRole('heading', { level: 1, name: 'Workflows' });
    await waitFor(() => expect(document.activeElement).toBe(heading));
    const empty = screen.getByText('You have not saved any workflow yet.');
    expect(heading.compareDocumentPosition(empty) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });
});
