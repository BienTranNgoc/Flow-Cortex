import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, settled, stubApi, type Handler, type RecordedCall } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { PrivacySection } from '../auth/PrivacySection';
import { CommunityFeatureGate } from './CommunityFeatureGate';
import { CommunitySettings } from './CommunitySettings';
import { MemberPage } from './MemberPage';
import { VisitorFrame } from './VisitorFrame';

const MEMBERS = '/api/v1/community/members';
const ANN = {
  username: 'ann',
  name: 'Ann Tran',
  bio: 'Makes videos',
  joinedMonth: '2026-10',
  hasAvatar: false,
  self: false,
  following: false,
  followsYou: true,
  listsOpen: true,
  followerCount: 1,
  followingCount: 2,
  workflowCount: 1,
};
const BEN = {
  username: 'ben',
  name: 'Ben Le',
  hasAvatar: false,
  open: true,
  following: false,
  self: false,
};
const NOT_FOUND = { status: 404, body: { status: 404, detail: 'Not found' } };

function api(routes: Record<string, Handler> = {}): RecordedCall[] {
  return stubApi({
    'GET /api/v1/features': { status: 200, body: { community: true } },
    'GET /api/v1/community/me': {
      status: 200,
      body: { username: 'me', enabled: true, openToVisitors: false, bio: '' },
    },
    'GET /api/v1/community/me/blocks': { status: 200, body: { items: [], nextCursor: null } },
    [`GET ${MEMBERS}/ann`]: { status: 200, body: ANN },
    [`GET ${MEMBERS}/ann/workflows`]: {
      status: 200,
      body: {
        items: [{ id: 'w1', name: 'Dub a clip', publishedAt: '2026-12-01T00:00:00Z' }],
        nextCursor: null,
      },
    },
    [`GET ${MEMBERS}/ann/followers`]: { status: 200, body: { items: [BEN], nextCursor: null } },
    ...routes,
  });
}

const open = (url = '/u/ann') =>
  renderRoute('/u/:username', url, <MemberPage />, <Route path="*" element={<p>Elsewhere</p>} />);

describe('community pages', () => {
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

  it('shows the profile, its numbers and its published workflows', async () => {
    api();
    open();

    expect(await screen.findByRole('heading', { name: 'Ann Tran' })).toBeInTheDocument();
    expect(screen.getByText('Makes videos')).toBeInTheDocument();
    expect(screen.getByText('Follows you')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '1 follower' })).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Dub a clip' })).toHaveAttribute(
      'href',
      '/workflows/w1',
    );
  });

  it('leaves hidden numbers out and links no closed list', async () => {
    api({
      [`GET ${MEMBERS}/ann`]: {
        status: 200,
        body: { ...ANN, listsOpen: false, followerCount: 4, followingCount: null },
      },
    });
    open('/u/ann?list=followers');

    const sections = await screen.findByRole('navigation', { name: 'Profile sections' });
    expect(within(sections).getByText('4 followers')).toBeInTheDocument();
    expect(within(sections).queryByRole('link', { name: /followers/ })).not.toBeInTheDocument();
    expect(within(sections).queryByText(/following/i)).not.toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Dub a clip' })).toBeInTheDocument();
  });

  it('follows, then offers to unfollow', async () => {
    let following = false;
    const calls = api({
      [`GET ${MEMBERS}/ann`]: () => ({ status: 200, body: { ...ANN, following } }),
      [`PUT ${MEMBERS}/ann/follow`]: () => {
        following = true;
        return { status: 204 };
      },
    });
    open();

    await userEvent.click(await screen.findByRole('button', { name: 'Follow' }));

    expect(await screen.findByRole('button', { name: 'Unfollow' })).toBeInTheDocument();
    expect(calls.filter((call) => call.method === 'PUT')).toHaveLength(1);
  });

  it('says why a follow was refused and links to the settings', async () => {
    api({
      [`PUT ${MEMBERS}/ann/follow`]: {
        status: 422,
        body: { status: 422, detail: 'Turn on your own page.', code: 'COMMUNITY_PROFILE_REQUIRED' },
      },
    });
    open();

    await userEvent.click(await screen.findByRole('button', { name: 'Follow' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Turn on your own page.');
    expect(within(alert).getByRole('link')).toHaveAttribute('href', '/profile');
  });

  it('blocks only after the confirmation, and can undo it', async () => {
    const calls = api({
      [`POST ${MEMBERS}/ann/block`]: {
        status: 200,
        body: { id: 'b1', username: 'ann', name: 'Ann Tran', blockedAt: '2026-12-23T00:00:00Z' },
      },
      'DELETE /api/v1/community/me/blocks/b1': { status: 204 },
    });
    open();

    await userEvent.click(await screen.findByRole('button', { name: 'Block' }));
    const dialog = screen.getByRole('dialog', { name: 'Block Ann Tran' });
    expect(dialog).toHaveTextContent('They are not told.');
    expect(dialog).toHaveTextContent('can still be read by anyone who is signed out');
    expect(calls.some((call) => call.method === 'POST')).toBe(false);
    await userEvent.click(within(dialog).getByRole('button', { name: 'Block' }));

    expect(
      await screen.findByRole('heading', { name: 'You blocked Ann Tran' }),
    ).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Unblock' }));
    expect(await screen.findByRole('heading', { name: 'Ann Tran' })).toBeInTheDocument();
  });

  it('lists followers a page at a time', async () => {
    let reads = 0;
    api({
      [`GET ${MEMBERS}/ann/followers`]: () => {
        reads += 1;
        return reads === 1
          ? { status: 200, body: { items: [BEN], nextCursor: 'next' } }
          : {
              status: 200,
              body: {
                items: [{ ...BEN, username: 'cat', name: 'Cat', open: false }],
                nextCursor: null,
              },
            };
      },
    });
    open('/u/ann?list=followers');

    expect(await screen.findByRole('link', { name: 'Ben Le' })).toHaveAttribute('href', '/u/ben');
    await userEvent.click(screen.getByRole('button', { name: 'Load more' }));

    expect(await screen.findByText('Cat')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Cat' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Load more' })).not.toBeInTheDocument();
  });

  it('tells a stranger nothing and the owner that the page is off', async () => {
    api({ [`GET ${MEMBERS}/ann`]: NOT_FOUND, [`GET ${MEMBERS}/me`]: NOT_FOUND });
    const first = open();
    expect(await screen.findByRole('heading', { name: 'Profile not found' })).toBeInTheDocument();
    first.unmount();

    open('/u/me');
    expect(
      await screen.findByRole('heading', { name: 'Your profile page is off' }),
    ).toBeInTheDocument();
  });

  it('offers a retry when the page could not be read', async () => {
    let fail = true;
    api({
      [`GET ${MEMBERS}/ann`]: () =>
        fail ? { status: 500, body: { status: 500 } } : { status: 200, body: ANN },
    });
    open();

    const retry = await screen.findByRole('button', { name: 'Retry' });
    fail = false;
    await userEvent.click(retry);

    expect(await screen.findByRole('heading', { name: 'Ann Tran' })).toBeInTheDocument();
  });

  it('sends everyone home while the switch is off', async () => {
    const calls = api({ 'GET /api/v1/features': { status: 200, body: { community: false } } });
    renderRoute(
      '/u/:username',
      '/u/ann',
      <CommunityFeatureGate>
        <MemberPage />
      </CommunityFeatureGate>,
      <Route path="/" element={<p>Home</p>} />,
    );

    expect(await screen.findByText('Home')).toBeInTheDocument();
    expect(calls.some((call) => call.path.startsWith(MEMBERS))).toBe(false);
  });

  it('keeps a visitor on a member page and guards every other route', async () => {
    setToken(null);
    api();
    const shell = <VisitorFrame>{<p>Guarded</p>}</VisitorFrame>;
    const page = renderRoute('/u/:username', '/u/ann', shell);
    expect(await screen.findByRole('link', { name: 'Sign in' })).toHaveAttribute('href', '/login');
    page.unmount();

    renderRoute('/profile', '/profile', shell);
    expect(screen.getByText('Guarded')).toBeInTheDocument();
  });

  it('asks a visitor to sign in instead of offering follow and block', async () => {
    setToken(null);
    api();
    open();

    expect(await screen.findByRole('link', { name: 'Sign in to follow' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Block' })).not.toBeInTheDocument();
  });

  it('saves the page settings', async () => {
    const calls = api({
      'GET /api/v1/community/me': {
        status: 200,
        body: { username: 'me', enabled: false, openToVisitors: false, bio: '' },
      },
      'PUT /api/v1/community/me': {
        status: 200,
        body: { username: 'me', enabled: true, openToVisitors: true, bio: 'Hi' },
      },
    });
    renderRoute('/profile', '/profile', <CommunitySettings username="me" />);

    const visitors = await screen.findByRole('checkbox', { name: /without signing in/ });
    expect(visitors).toBeDisabled();
    await userEvent.click(screen.getByRole('checkbox', { name: 'Turn on my page' }));
    await userEvent.click(visitors);
    await userEvent.type(screen.getByRole('textbox', { name: 'Bio' }), 'Hi');
    await userEvent.click(screen.getByRole('button', { name: 'Save page settings' }));

    expect(await screen.findByRole('link', { name: 'View my page' })).toHaveAttribute(
      'href',
      '/u/me',
    );
    expect(calls.find((call) => call.method === 'PUT')?.body).toEqual({
      enabled: true,
      openToVisitors: true,
      bio: 'Hi',
    });
  });

  it('says beside each privacy choice what it does, and that messages have no effect yet', async () => {
    api({
      'GET /api/v1/auth/profile/preferences': {
        status: 200,
        body: {
          privacy: {
            profile: 'everyone',
            activity: 'followers',
            message: 'everyone',
            stats: 'show',
          },
        },
      },
    });
    renderRoute('/profile', '/profile', <PrivacySection />);

    expect(await screen.findByText(/No effect yet/)).toBeInTheDocument();
    expect(screen.getByLabelText('Who can message you')).toHaveAccessibleDescription(
      /No effect yet/,
    );
    expect(screen.getByLabelText('Who can see your activity')).toHaveValue('followers');
  });

  it('needs a username first and unblocks from the list', async () => {
    let blocked = [
      { id: 'b1', username: 'ben', name: 'Ben Le', blockedAt: '2026-12-23T00:00:00Z' },
    ];
    api({
      'GET /api/v1/community/me': {
        status: 200,
        body: { username: null, enabled: false, openToVisitors: false, bio: '' },
      },
      'GET /api/v1/community/me/blocks': () => ({
        status: 200,
        body: { items: blocked, nextCursor: null },
      }),
      'DELETE /api/v1/community/me/blocks/b1': () => {
        blocked = [];
        return { status: 204 };
      },
    });
    const { queryClient } = renderRoute(
      '/profile',
      '/profile',
      <CommunitySettings username={undefined} />,
    );

    expect(await screen.findByRole('checkbox', { name: 'Turn on my page' })).toBeDisabled();
    await userEvent.click(await screen.findByRole('button', { name: 'Unblock Ben Le' }));

    expect(await screen.findByText('You have not blocked anyone.')).toBeInTheDocument();
    await settled(queryClient);
    await waitFor(() => expect(screen.queryByText('Ben Le')).not.toBeInTheDocument());
  });
});
