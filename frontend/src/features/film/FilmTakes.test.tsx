import type { Film, FilmScene } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { pollInterval } from './filmModel';
import { FilmPage } from './FilmPage';
import { film, FILM_ID, FILM_PATH, finishedFilm, NONE, shotScene } from './filmTestKit';

const RESHOOT = `POST ${FILM_PATH}/scenes/reshoot`;
const TAKE = `PUT ${FILM_PATH}/scenes/s1/take`;

/** The film with this first scene. */
const withFirst = (first: FilmScene, over: Partial<Film> = {}) =>
  finishedFilm({ scenes: [first, shotScene(2)], ...over });
const waiting = { state: 'PENDING', retryCredits: NONE } as const;
const running = {
  state: 'RUNNING',
  retryCredits: NONE,
  tries: 2,
  heardAt: '2026-12-28T07:30:00Z',
} as const;

function open(read: () => Film, routes: Record<string, Handler> = {}) {
  const calls = stubApi({
    [`GET ${FILM_PATH}`]: () => ({ status: 200, body: read() }),
    ...routes,
  });
  const { queryClient } = renderRoute('/films/:id', '/films/f1', <FilmPage />);
  /** What a later read brings. */
  const show = (next: Film) =>
    act(() => {
      queryClient.setQueryData(['films', FILM_ID], next);
    });
  const sent = () => calls.filter((call) => call.method !== 'GET').map((call) => call.body);
  return { sent, show, user: userEvent.setup() };
}

const again = () => screen.findByRole('button', { name: /one more time scene 1/ });
const takes = () => screen.findByRole('list', { name: 'Takes' });
const field = () => screen.findByRole('textbox', { name: /Direction for the new take/ });
const strip = () =>
  within(screen.getByRole('list', { name: 'Scenes' })).getByRole('button', { name: /^Scene 1/ });

describe('the takes of a shot scene', () => {
  it('shows a single take as in use and offers another one at its price', async () => {
    open(() => finishedFilm());

    const items = within(await takes()).getAllByRole('listitem');
    expect(items).toHaveLength(1);
    expect(items[0]).toHaveTextContent('Take 1');
    expect(items[0]).toHaveTextContent('In use');
    expect(screen.queryByRole('button', { name: /^Use take/ })).toBeNull();
    expect(await again()).toHaveTextContent('270');
  });

  it('shows every take with its clip and direction and which one is in use', async () => {
    open(() => withFirst(shotScene(1, 3, 2)));

    const list = await takes();
    const items = within(list).getAllByRole('listitem');
    expect(items).toHaveLength(3);
    expect(items[1]).toHaveTextContent('Direction 2');
    expect(items[1]).toHaveTextContent('In use');
    expect(within(list).getAllByText('In use')).toHaveLength(1);
    expect(within(list).getByLabelText('Take 3 of scene 1')).toHaveAttribute(
      'src',
      'https://files.test/scene-1-3.mp4?sig=1',
    );
    expect(within(list).getAllByRole('button', { name: /^Use take/ })).toHaveLength(2);
  });

  it('shows no takes before a clip was made', async () => {
    open(() => film());

    expect(await screen.findByRole('heading', { name: 'Scene 1' })).toBeInTheDocument();
    expect(screen.queryByRole('list', { name: 'Takes' })).toBeNull();
  });

  it('plays the earlier clip while a new one is made, and says so', async () => {
    const { user } = open(() => withFirst(shotScene(1, 1, 1, running)));

    expect(await screen.findByText('This scene is being shot.')).toBeInTheDocument();
    expect(strip()).toHaveTextContent('Shooting again');
    expect(await again()).toHaveAttribute('aria-disabled', 'true');
    await user.click(strip());
    expect(screen.getByLabelText('Clip of scene 1')).toHaveAttribute(
      'src',
      'https://files.test/scene-1-1.mp4?sig=1',
    );
  });

  it('says that a scene waits to be shot again', async () => {
    open(() => withFirst(shotScene(1, 1, 1, waiting)));

    expect(await screen.findByText('This scene waits to be shot again.')).toBeInTheDocument();
    expect(strip()).toHaveTextContent('Waiting to be shot again');
  });

  it('keeps the earlier clip after a failure, says why and offers the scene again', async () => {
    const failed = shotScene(1, 1, 1, { failureCode: 'provider_timeout', tries: 2 });
    open(() => withFirst(failed));

    expect(await screen.findByText(/the earlier one is still used/)).toHaveTextContent(
      /Error code: provider_timeout/,
    );
    expect(strip()).toHaveTextContent('Not shot again');
    expect(await again()).not.toHaveAttribute('aria-disabled', 'true');
  });

  it('holds both presses with a reason while the film is put together', async () => {
    const first = shotScene(1, 2, 2, { retryCredits: NONE });
    const { sent, user } = open(() => withFirst(first, { status: 'FINISHING', choosable: false }));

    expect(await screen.findByText(/Wait until the film is put together/)).toBeInTheDocument();
    const use = screen.getByRole('button', { name: /^Use take 1/ });
    expect(use).toHaveAttribute('aria-disabled', 'true');
    await user.click(use);
    await user.click(await again());
    expect(sent()).toEqual([]);
  });

  it('is read while a clip of the finished film is on its way and not once it rests', () => {
    expect(pollInterval(withFirst(shotScene(1, 1, 1, waiting)))).toBe(4000);
    expect(pollInterval(withFirst(shotScene(1, 1, 1, running)))).toBe(4000);
    expect(pollInterval(finishedFilm())).toBe(false);
  });
});

describe('another take', () => {
  it('sends the scene, its tries, the direction and the price once', async () => {
    const shooting = withFirst(shotScene(1, 1, 1, waiting));
    let answer: (reply: { status: number; body: Film }) => void = () => {};
    const { sent, user } = open(() => finishedFilm(), {
      [RESHOOT]: () => new Promise((resolve) => (answer = resolve)),
    });
    const button = await again();
    await user.type(await field(), 'Slower');

    await user.click(button);
    await user.click(button);
    await waitFor(() => expect(sent()).toHaveLength(1));
    answer({ status: 202, body: shooting });

    expect(await screen.findByText('This scene waits to be shot again.')).toBeInTheDocument();
    expect(button).toHaveAttribute('aria-disabled', 'true');
    expect(button).toHaveFocus();
    expect(sent()).toEqual([
      { scenes: [{ sceneId: 's1', after: 1, note: 'Slower' }], credits: 270 },
    ]);
  });

  it('starts with the direction of the clip in use, which can be removed', async () => {
    const { sent, user } = open(() => withFirst(shotScene(1, 2)), {
      [RESHOOT]: { status: 202, body: withFirst(shotScene(1, 2, 2, waiting)) },
    });

    expect(await field()).toHaveValue('Direction 2');
    expect(await field()).toHaveAttribute('maxlength', '300');
    await user.clear(await field());
    await user.click(await again());

    await waitFor(() => expect(sent()).toHaveLength(1));
    expect(sent()).toEqual([{ scenes: [{ sceneId: 's1', after: 2, note: '' }], credits: 270 }]);
  });

  it('keeps the direction typed for a clip that then failed', async () => {
    const { show, user } = open(() => withFirst(shotScene(1, 2)), {
      [RESHOOT]: { status: 202, body: withFirst(shotScene(1, 2, 2, waiting)) },
    });
    await user.clear(await field());
    await user.type(await field(), 'Slower');
    await user.click(await again());
    await waitFor(() => expect(strip()).toHaveTextContent('Waiting to be shot again'));

    show(withFirst(shotScene(1, 2, 2, { failureCode: 'provider_timeout', tries: 3 })));

    expect(await screen.findByText(/the earlier one is still used/)).toBeInTheDocument();
    expect(await field()).toHaveValue('Slower');
  });

  it.each([
    [shotScene(1, 2), 'Scene 1 was shot again.'],
    [
      shotScene(1, 1, 1, { failureCode: 'provider_timeout', tries: 2 }),
      'Scene 1 could not be shot again.',
    ],
  ])('says once how it ended: %#', async (ended, sentence) => {
    const { show, user } = open(() => finishedFilm(), {
      [RESHOOT]: { status: 202, body: withFirst(shotScene(1, 1, 1, waiting)) },
    });
    await user.click(await again());
    await waitFor(() => expect(strip()).toHaveTextContent('Waiting to be shot again'));

    show(withFirst(ended));

    expect(await screen.findByText(sentence)).toBeInTheDocument();
  });
});

describe('the clip in use', () => {
  it('is changed with the keyboard for nothing, and the focus stays at the take', async () => {
    const back = withFirst(shotScene(1, 2, 1), {
      offers: [{ action: 'REBUILD', credits: 200 }],
      rebuild: { credits: 200, after: 4, failureCode: NONE },
    });
    const { sent, user } = open(() => withFirst(shotScene(1, 2)), {
      [TAKE]: { status: 200, body: back },
    });
    const use = await screen.findByRole('button', { name: /^Use take 1/ });
    expect(screen.getByText('Choosing another take costs nothing.')).toBeInTheDocument();

    act(() => use.focus());
    await user.keyboard('{Enter}');

    await waitFor(() => expect(screen.queryByRole('button', { name: /^Use take 1/ })).toBeNull());
    expect(sent()).toEqual([{ takeId: 't1-1' }]);
    expect(screen.getByText('In use')).toHaveFocus();
    expect(screen.getByRole('button', { name: /^Use take 2/ })).toBeInTheDocument();
    expect(screen.getByText('Another take of scene 1 is now in use.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Rebuild the film/ })).toHaveTextContent('200');
  });

  it('can be changed while a clip is made, which is then still charged', async () => {
    const { sent, user } = open(() => withFirst(shotScene(1, 2, 2, running)), {
      [TAKE]: { status: 200, body: withFirst(shotScene(1, 2, 1, running)) },
    });

    expect(await screen.findByText(/still charged/)).toBeInTheDocument();
    await user.click(await screen.findByRole('button', { name: /^Use take 1/ }));

    await waitFor(() => expect(sent()).toEqual([{ takeId: 't1-1' }]));
  });

  it('can be changed in a stopped film whose scenes cannot be shot again yet', async () => {
    const stopped = film({
      status: 'STORYBOARD',
      failureCode: 'run_timeout',
      offers: [{ action: 'RESUME', credits: 150 }],
      scenes: [shotScene(1, 2, 1, { retryCredits: NONE }), shotScene(2)],
      choosable: true,
    });
    const { sent, user } = open(() => stopped, { [TAKE]: { status: 200, body: stopped } });

    await user.click(await screen.findByRole('button', { name: /^Use take 2/ }));

    await waitFor(() => expect(sent()).toEqual([{ takeId: 't1-2' }]));
    expect(screen.queryByRole('button', { name: /one more time/ })).toBeNull();
  });

  it('is not called unchanged after a lost answer when it did change', async () => {
    let current = withFirst(shotScene(1, 2));
    const { user } = open(() => current, {
      [TAKE]: () => {
        current = withFirst(shotScene(1, 2, 1));
        return { status: 502 };
      },
    });

    await user.click(await screen.findByRole('button', { name: /^Use take 1/ }));

    expect(await screen.findByRole('button', { name: /^Use take 2/ })).toBeInTheDocument();
    expect(screen.queryByRole('alert')).toBeNull();
  });
});
