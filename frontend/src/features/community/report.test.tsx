import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { PostPage } from './PostPage';

const POST_PATH = '/api/v1/community/posts/p1';
const POST = {
  id: 'p1',
  author: { username: 'ann', name: 'Ann Tran', hasAvatar: false },
  own: false,
  body: 'My first clip',
  createdAt: '2026-12-23T02:00:00Z',
  editedAt: null,
  images: [],
  workflow: null,
  likeCount: 0,
  replyCount: 2,
  liked: false,
  saved: false,
};
const REPLIES = [
  {
    id: 'r1',
    author: { username: 'ben', name: 'Ben', hasAvatar: false },
    own: false,
    body: 'From Ben',
    createdAt: '2026-12-23T03:00:00Z',
  },
  {
    id: 'r2',
    author: { username: 'me', name: 'Me', hasAvatar: false },
    own: true,
    body: 'From me',
    createdAt: '2026-12-23T04:00:00Z',
  },
];

function openPost(routes: Record<string, Handler> = {}, post: object = POST) {
  const calls = stubApi({
    'GET /api/v1/features': { status: 200, body: { community: true } },
    [`GET ${POST_PATH}`]: { status: 200, body: post },
    [`GET ${POST_PATH}/replies`]: { status: 200, body: { items: REPLIES, nextCursor: null } },
    ...routes,
  });
  renderRoute('/community/posts/:postId', '/community/posts/p1', <PostPage />);
  return calls;
}

describe('report a post or reply', () => {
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

  it('is offered on what others wrote and not on own content', async () => {
    openPost({}, { ...POST, own: true });

    expect(await screen.findByRole('button', { name: 'Report the reply by Ben' })).toBeVisible();
    expect(screen.getAllByRole('button', { name: /^Report/ })).toHaveLength(1);
  });

  it('needs a reason, sends it with the note and then says it was sent', async () => {
    const calls = openPost({ [`POST ${POST_PATH}/report`]: { status: 204 } });
    const button = await screen.findByRole('button', { name: 'Report the post by Ann Tran' });

    await userEvent.click(button);
    const dialog = within(
      await screen.findByRole('dialog', { name: 'Report the post by Ann Tran' }),
    );
    expect(dialog.getAllByRole('radio').map((radio) => radio.getAttribute('value'))).toEqual([
      'spam',
      'harmful',
      'scam',
      'inappropriate',
      'other',
    ]);
    await userEvent.click(dialog.getByRole('button', { name: 'Send report' }));
    expect(dialog.getByRole('alert')).toHaveTextContent('Choose a reason.');
    expect(calls.some((call) => call.method === 'POST')).toBe(false);

    await userEvent.click(dialog.getByRole('radio', { name: 'Scam' }));
    await userEvent.type(dialog.getByLabelText('Details (optional)'), 'Asks for money');
    await userEvent.click(dialog.getByRole('button', { name: 'Send report' }));

    expect(await dialog.findByText(/You reported this/)).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({
      reason: 'scam',
      details: 'Asks for money',
    });
    await userEvent.click(dialog.getByRole('button', { name: 'Close' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('reports a reply under its post and leaves an empty note out', async () => {
    const calls = openPost({ [`POST ${POST_PATH}/replies/r1/report`]: { status: 204 } });

    await userEvent.click(await screen.findByRole('button', { name: 'Report the reply by Ben' }));
    const dialog = within(await screen.findByRole('dialog'));
    await userEvent.click(dialog.getByRole('radio', { name: 'Spam' }));
    await userEvent.click(dialog.getByRole('button', { name: 'Send report' }));

    expect(await dialog.findByText(/You reported this/)).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ reason: 'spam' });
  });

  it('says why a report was refused and keeps the form', async () => {
    openPost({
      [`POST ${POST_PATH}/report`]: {
        status: 429,
        body: { status: 429, detail: 'You reported many times this hour.' },
      },
    });

    await userEvent.click(
      await screen.findByRole('button', { name: 'Report the post by Ann Tran' }),
    );
    const dialog = within(await screen.findByRole('dialog'));
    await userEvent.click(dialog.getByRole('radio', { name: 'Spam' }));
    await userEvent.click(dialog.getByRole('button', { name: 'Send report' }));

    expect(await dialog.findByText('You reported many times this hour.')).toBeInTheDocument();
    expect(dialog.getByRole('button', { name: 'Send report' })).toBeEnabled();
  });
});
