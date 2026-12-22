import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, stubApi, type Handler, type RecordedCall } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { FeedPage } from './FeedPage';
import { PostPage } from './PostPage';

const POSTS = '/api/v1/community/posts';
const POST = {
  id: 'p1',
  author: { username: 'ann', name: 'Ann Tran', hasAvatar: false },
  own: false,
  body: 'My first clip',
  createdAt: '2026-12-23T02:00:00Z',
  editedAt: null,
  images: [],
  workflow: null,
  likeCount: 2,
  replyCount: 1,
  liked: false,
  saved: false,
};
const REPLY = {
  id: 'r1',
  author: { username: 'me', name: 'Me', hasAvatar: false },
  own: true,
  body: 'Nice',
  createdAt: '2026-12-23T03:00:00Z',
};
const page = (items: unknown[], nextCursor: string | null = null) => ({
  status: 200,
  body: { items, nextCursor },
});

function api(routes: Record<string, Handler> = {}): RecordedCall[] {
  return stubApi({
    'GET /api/v1/features': { status: 200, body: { community: true } },
    'GET /api/v1/community/me': {
      status: 200,
      body: { username: 'me', enabled: true, openToVisitors: false, bio: '' },
    },
    'GET /api/v1/community/members/me/workflows': page([
      { id: 'w1', name: 'Dub a clip', publishedAt: '2026-12-01T00:00:00Z' },
    ]),
    [`GET ${POSTS}`]: page([POST]),
    [`GET ${POSTS}/p1`]: { status: 200, body: POST },
    [`GET ${POSTS}/p1/replies`]: page([REPLY]),
    ...routes,
  });
}

const openFeed = (url = '/community') => renderRoute('/community', url, <FeedPage />);
const openPost = () =>
  renderRoute(
    '/community/posts/:postId',
    '/community/posts/p1',
    <PostPage />,
    <Route path="/community" element={<p>The feed</p>} />,
  );

const imageInput = () => document.querySelector<HTMLInputElement>('input[type="file"]')!;

describe('community feed', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    setToken('t', true);
    restoreDialog = stubModalDialog();
    let made = 0;
    URL.createObjectURL = vi.fn(() => `blob:${(made += 1)}`);
    URL.revokeObjectURL = vi.fn();
  });
  afterEach(() => {
    restoreDialog();
    setToken(null);
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('publishes text with an uploaded image and a workflow', async () => {
    const calls = api({
      'POST /api/v1/profile/images/uploads': {
        status: 201,
        body: { uploadId: 'u1', url: 'https://store/u1', method: 'PUT', headers: {} },
      },
      'PUT https://store/u1': { status: 200 },
      [`POST ${POSTS}`]: { status: 201, body: { ...POST, own: true } },
    });
    openFeed();

    await userEvent.type(
      await screen.findByRole('textbox', { name: 'What do you want to share?' }),
      'Hello',
    );
    await userEvent.upload(
      imageInput(),
      new File(['x'], 'photo.png', { type: 'image/png' }),
    );
    expect(screen.getByRole('img', { name: 'Chosen image 1' })).toBeInTheDocument();
    await userEvent.selectOptions(
      await screen.findByRole('combobox', { name: 'Attach a published workflow' }),
      'Dub a clip',
    );
    await userEvent.click(screen.getByRole('button', { name: 'Post' }));

    expect(await screen.findByText('✓ Posted')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST' && call.path === POSTS)?.body).toEqual({
      body: 'Hello',
      imageUploadIds: ['u1'],
      workflowId: 'w1',
    });
  });

  it('refuses a fifth image and keeps the text when publishing fails', async () => {
    api({
      'POST /api/v1/profile/images/uploads': { status: 500, body: { status: 500 } },
    });
    openFeed();
    const text = await screen.findByRole('textbox', { name: 'What do you want to share?' });
    await userEvent.type(text, 'Hello');

    await userEvent.upload(
      imageInput(),
      [1, 2, 3, 4, 5].map((n) => new File(['x'], `${n}.png`, { type: 'image/png' })),
    );
    expect(screen.getByRole('alert')).toHaveTextContent('A post holds up to 4 images.');
    expect(screen.getAllByRole('img', { name: /Chosen image/ })).toHaveLength(4);
    await userEvent.click(screen.getByRole('button', { name: 'Remove image 4' }));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Post' }));
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(text).toHaveValue('Hello');
  });

  it('chooses images with a labelled button that opens the hidden file input', async () => {
    api();
    openFeed();
    const button = await screen.findByRole('button', { name: 'Choose images' });
    expect(button).toHaveAccessibleDescription(/Up to 4 images/);
    expect(imageInput()).not.toBeVisible();
    const opened = vi.spyOn(imageInput(), 'click');

    button.focus();
    await userEvent.keyboard('{Enter}');

    expect(opened).toHaveBeenCalledTimes(1);
  });

  it('gives the focus back to the image button after an image is removed from a full post', async () => {
    api();
    openFeed();
    const button = await screen.findByRole('button', { name: 'Choose images' });
    await userEvent.upload(
      imageInput(),
      [1, 2, 3, 4].map((n) => new File(['x'], `${n}.png`, { type: 'image/png' })),
    );
    expect(button).toBeDisabled();

    await userEvent.click(screen.getByRole('button', { name: 'Remove image 4' }));

    expect(button).toBeEnabled();
    expect(button).toHaveFocus();
  });

  it('asks for a page before posting, and still shows the feed', async () => {
    api({
      'GET /api/v1/community/me': {
        status: 200,
        body: { username: 'me', enabled: false, openToVisitors: false, bio: '' },
      },
    });
    openFeed();

    expect(await screen.findByText(/Turn on your public page to post/)).toBeInTheDocument();
    expect(await screen.findByText('My first clip')).toBeInTheDocument();
    expect(screen.queryByRole('form', { name: 'Write a post' })).not.toBeInTheDocument();
  });

  it('likes and saves in place, and says why a like was refused', async () => {
    let refuse = false;
    api({
      [`PUT ${POSTS}/p1/like`]: () =>
        refuse
          ? {
              status: 422,
              body: { status: 422, detail: 'Page first.', code: 'COMMUNITY_PROFILE_REQUIRED' },
            }
          : { status: 204 },
      [`DELETE ${POSTS}/p1/like`]: { status: 204 },
      [`PUT ${POSTS}/p1/save`]: { status: 204 },
    });
    openFeed();

    const like = await screen.findByRole('button', { name: 'Like' });
    await userEvent.click(like);
    expect(await screen.findByText('3 likes')).toBeInTheDocument();
    expect(like).toHaveAttribute('aria-pressed', 'true');
    await userEvent.click(like);
    expect(await screen.findByText('2 likes')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Save' })).toHaveAttribute('aria-pressed', 'true'),
    );

    refuse = true;
    await userEvent.click(like);
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Page first.');
    expect(within(alert).getByRole('link')).toHaveAttribute('href', '/profile');
  });

  it('shows a post once when the next page repeats it', async () => {
    let reads = 0;
    api({
      [`GET ${POSTS}`]: () => {
        reads += 1;
        return reads === 1
          ? page([POST], 'next')
          : page([POST, { ...POST, id: 'p2', body: 'Another' }]);
      },
    });
    openFeed('/community?sort=popular');

    await userEvent.click(await screen.findByRole('button', { name: 'Load more' }));

    expect(await screen.findByText('Another')).toBeInTheDocument();
    expect(screen.getAllByText('My first clip')).toHaveLength(1);
    expect(screen.getByRole('link', { name: 'Popular' })).toHaveAttribute('aria-current', 'page');
  });

  it('names no workflow that is gone, and says when a list is empty', async () => {
    api({
      [`GET ${POSTS}`]: page([{ ...POST, workflow: { id: null, name: null } }]),
    });
    const feed = openFeed();
    expect(
      await screen.findByText('This workflow is no longer available.'),
    ).toBeInTheDocument();
    feed.unmount();

    api({ [`GET ${POSTS}`]: page([]) });
    openFeed('/community?sort=saved');
    expect(await screen.findByText('You have not saved any post.')).toBeInTheDocument();
  });

  it('copies the link, or shows it when the clipboard refuses', async () => {
    api();
    const user = userEvent.setup();
    const write = vi.spyOn(navigator.clipboard, 'writeText').mockResolvedValue(undefined);
    openFeed();

    const share = await screen.findByRole('button', { name: 'Copy link' });
    await user.click(share);
    expect(await screen.findByText('Link copied')).toBeInTheDocument();
    expect(write).toHaveBeenCalledWith(`${window.location.origin}/community/posts/p1`);

    write.mockRejectedValue(new Error('denied'));
    await user.click(share);
    expect(await screen.findByText(/Copy this link: .*\/community\/posts\/p1/)).toBeInTheDocument();
  });

  it('lets the author edit and delete, and nobody else', async () => {
    const calls = api({
      [`GET ${POSTS}/p1`]: { status: 200, body: { ...POST, own: true } },
      [`PUT ${POSTS}/p1`]: {
        status: 200,
        body: { ...POST, own: true, body: 'Better', editedAt: '2026-12-23T04:00:00Z' },
      },
      [`DELETE ${POSTS}/p1`]: { status: 204 },
    });
    openPost();

    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }));
    const text = screen.getByRole('textbox', { name: 'Edit the text of your post' });
    await userEvent.clear(text);
    await userEvent.type(text, 'Better');
    await userEvent.click(screen.getByRole('button', { name: 'Save changes' }));
    expect(await screen.findByText('Better')).toBeInTheDocument();
    expect(screen.getByText(/edited/)).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Delete' }));
    expect(calls.some((call) => call.method === 'DELETE')).toBe(false);
    await userEvent.click(
      within(screen.getByRole('dialog', { name: 'Delete this post?' })).getByRole('button', {
        name: 'Delete',
      }),
    );
    expect(await screen.findByText('The feed')).toBeInTheDocument();
  });

  it('adds a reply and deletes only an own one', async () => {
    let replies: unknown[] = [{ ...REPLY, id: 'r0', own: false, body: 'From Ben' }];
    const calls = api({
      [`GET ${POSTS}/p1/replies`]: () => page(replies),
      [`POST ${POSTS}/p1/replies`]: () => {
        replies = [...replies, REPLY];
        return { status: 201, body: { id: 'r1' } };
      },
      [`DELETE ${POSTS}/p1/replies/r1`]: () => {
        replies = replies.slice(0, 1);
        return { status: 204 };
      },
    });
    openPost();

    expect(await screen.findByText('From Ben')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Delete reply' })).not.toBeInTheDocument();
    await userEvent.type(screen.getByRole('textbox', { name: 'Write a reply' }), 'Nice');
    await userEvent.click(screen.getByRole('button', { name: 'Reply' }));

    expect(await screen.findByText('2 replies')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ body: 'Nice' });
    await userEvent.click(await screen.findByRole('button', { name: 'Delete reply' }));
    await userEvent.click(
      within(screen.getByRole('dialog', { name: 'Delete this reply?' })).getByRole('button', {
        name: 'Delete reply',
      }),
    );
    await waitFor(() => expect(screen.queryByText('Nice')).not.toBeInTheDocument());
    expect(screen.getByText('1 reply')).toBeInTheDocument();
  });

  it('says a post is missing, or offers a retry when it could not be read', async () => {
    api({ [`GET ${POSTS}/p1`]: { status: 404, body: { status: 404 } } });
    const missing = openPost();
    expect(await screen.findByRole('heading', { name: 'Post not found' })).toBeInTheDocument();
    missing.unmount();

    api({ [`GET ${POSTS}/p1`]: { status: 500, body: { status: 500 } } });
    openPost();
    expect(await screen.findByRole('button', { name: 'Retry' })).toBeInTheDocument();
  });
});
