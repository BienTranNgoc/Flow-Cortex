import { setToken } from '@flow-cortex/api-client';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, useLocation } from 'react-router-dom';
import { renderRoute, stubApi, type Handler } from '../../../test/fakeApi';
import { stubModalDialog } from '../../../test/modalDialog';
import { SharedWorkflowPage } from './SharedWorkflowPage';
import { ShareWorkflowButton } from './ShareWorkflowButton';

const API = '/api/v1/workflows';
const SETTINGS = { visibility: 'unlisted', shareKey: 'k1', keyExpiresAt: null };
const EMPTY_PAGE = { status: 200, body: { data: [], meta: { hasMore: false } } };
const PEOPLE = {
  status: 200,
  body: {
    data: [{ userId: 'u1', name: 'Mai', grantedAt: '2026-12-01T00:00:00Z' }],
    meta: { hasMore: false },
  },
};

async function openDialog(routes: Record<string, Handler>, status: 'draft' | 'published' = 'published') {
  const calls = stubApi({
    [`GET ${API}/w1/sharing`]: { status: 200, body: SETTINGS },
    [`GET ${API}/w1/link-grants`]: EMPTY_PAGE,
    ...routes,
  });
  renderRoute('/', '/', <ShareWorkflowButton workflow={{ id: 'w1', owned: true, status }} />);
  await userEvent.click(screen.getByRole('button', { name: 'Share' }));
  return calls;
}

describe('share dialog', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
    setToken('t', true);
  });
  afterEach(() => {
    restore();
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('is not offered to anyone but the owner', () => {
    renderRoute(
      '/',
      '/',
      <ShareWorkflowButton workflow={{ id: 'w1', owned: false, status: 'published' }} />,
    );

    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });

  it('shows the link of an unlisted workflow and copies it', async () => {
    const user = userEvent.setup();
    const copied = vi.spyOn(navigator.clipboard, 'writeText').mockResolvedValue();
    await openDialog({});

    const url = `${window.location.origin}/w/k1`;
    expect(await screen.findByLabelText('Share link')).toHaveValue(url);
    await user.click(screen.getByRole('button', { name: 'Copy link' }));

    expect(copied).toHaveBeenCalledWith(url);
    expect(await screen.findByText('Link copied.')).toBeInTheDocument();
  });

  it('says a draft link does not open yet', async () => {
    await openDialog({}, 'draft');

    expect(await screen.findByText(/opens once you publish/)).toBeInTheDocument();
  });

  it('shows no dead link once it has expired', async () => {
    await openDialog({
      [`GET ${API}/w1/sharing`]: {
        status: 200,
        body: { ...SETTINGS, keyExpiresAt: '2020-01-01T00:00:00Z' },
      },
    });

    expect(await screen.findByText(/This link has expired/)).toBeInTheDocument();
    expect(screen.queryByLabelText('Share link')).not.toBeInTheDocument();
  });

  it('replaces the link only after a confirmation', async () => {
    const calls = await openDialog({
      [`POST ${API}/w1/regenerate-key`]: { status: 200, body: { ...SETTINGS, shareKey: 'k2' } },
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Replace link' }));
    expect(calls.some((call) => call.method === 'POST')).toBe(false);

    const confirm = screen.getByRole('dialog', { name: 'Replace this link?' });
    await userEvent.click(within(confirm).getByRole('button', { name: 'Replace link' }));

    await waitFor(() =>
      expect(screen.getByLabelText('Share link')).toHaveValue(`${window.location.origin}/w/k2`),
    );
  });

  it('removes one person after a confirmation and reads the list again', async () => {
    let removed = false;
    await openDialog({
      [`GET ${API}/w1/link-grants`]: () => (removed ? EMPTY_PAGE : PEOPLE),
      [`DELETE ${API}/w1/link-grants/u1`]: () => {
        removed = true;
        return { status: 200, body: { revoked: 1 } };
      },
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Remove Mai' }));
    const confirm = screen.getByRole('dialog', { name: 'Remove this person?' });
    await userEvent.click(within(confirm).getByRole('button', { name: 'Remove' }));

    expect(await screen.findByText(/Nobody has opened the workflow/)).toBeInTheDocument();
    expect(screen.getByText('Access removed.')).toBeInTheDocument();
  });

  it('reads the access log only when it is unfolded', async () => {
    const calls = await openDialog({
      [`GET ${API}/w1/access-log`]: {
        status: 200,
        body: {
          data: [{ id: 'e1', accessedAt: '2026-12-01T00:00:00Z', userId: null, network: '10.0.0.0' }],
          meta: { hasMore: false, total7d: 3 },
        },
      },
    });
    const log = (await screen.findByText('Access log')).closest('details') as HTMLDetailsElement;
    expect(calls.some((call) => call.path.endsWith('/access-log'))).toBe(false);

    log.open = true;
    fireEvent(log, new Event('toggle'));

    expect(await screen.findByText('Signed-out visitor')).toBeInTheDocument();
    expect(screen.getByText('3 views in the last 7 days')).toBeInTheDocument();
  });
});

const SHARED = {
  id: 'w1',
  name: 'Echo Demo',
  authorName: 'Mai',
  steps: [{ stepOrder: 1, name: 'Say it', type: 'echo' }],
};

function LoginProbe() {
  const { state } = useLocation();
  return <p>{`return to ${(state as { from?: string } | null)?.from}`}</p>;
}

/** `/verify-phone` reads the page to go back to as a location, not as a string. */
function PhoneProbe() {
  const { state } = useLocation();
  return <p>{`return to ${(state as { from?: { pathname?: string } } | null)?.from?.pathname}`}</p>;
}

function openLink(reply: Handler, routes: Record<string, Handler> = {}) {
  stubApi({ [`GET ${API}/by-key/k1`]: reply, ...routes });
  renderRoute(
    '/w/:key',
    '/w/k1',
    <SharedWorkflowPage />,
    <>
      <Route path="/login" element={<LoginProbe />} />
      <Route path="/workflows/:id" element={<p>Workflow page</p>} />
    </>,
  );
}

describe('shared link page', () => {
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('shows the preview signed out and comes back after sign-in', async () => {
    openLink({ status: 200, body: SHARED });

    expect(await screen.findByRole('heading', { name: 'Echo Demo' })).toBeInTheDocument();
    expect(screen.getByText('Say it')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Open workflow' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('link', { name: 'Sign in' }));

    expect(screen.getByText('return to /w/k1')).toBeInTheDocument();
  });

  it('lets a member in through the key and goes to the workflow', async () => {
    setToken('t', true);
    openLink(
      { status: 200, body: SHARED },
      { [`GET ${API}/w1`]: { status: 200, body: { id: 'w1' } } },
    );

    await userEvent.click(await screen.findByRole('button', { name: 'Open workflow' }));

    expect(await screen.findByText('Workflow page')).toBeInTheDocument();
  });

  it.each([
    [410, /has expired/],
    [404, /no longer works/],
    [429, /Too many tries/],
  ])('explains a %s answer', async (status, text) => {
    openLink({ status, body: { status } });

    expect(await screen.findByRole('alert')).toHaveTextContent(text);
    expect(screen.queryByRole('link', { name: 'Sign in' })).not.toBeInTheDocument();
  });

  it.each([
    [{ phoneVerificationRequired: true }, '/verify-phone', 'return to /w/k1'],
    [{ accountDeletion: { status: 'pending' } }, '/account-deletion', 'Deletion page'],
  ])('sends a held member (%o) to %s instead of showing a refusal', async (me, path, text) => {
    setToken('t', true);
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: { id: 'u1', ...me } },
      [`GET ${API}/by-key/k1`]: { status: 403, body: { status: 403 } },
    });
    renderRoute(
      '/w/:key',
      '/w/k1',
      <SharedWorkflowPage />,
      <Route path={path} element={path === '/verify-phone' ? <PhoneProbe /> : <p>{text}</p>} />,
    );

    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('takes the button away when the link dies before it is pressed', async () => {
    setToken('t', true);
    openLink({ status: 200, body: SHARED }, { [`GET ${API}/w1`]: { status: 410, body: {} } });

    await userEvent.click(await screen.findByRole('button', { name: 'Open workflow' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('has expired');
    expect(screen.queryByRole('button', { name: 'Open workflow' })).not.toBeInTheDocument();
  });
});
