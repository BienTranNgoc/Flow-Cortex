import type { Film, FilmScene, FilmTake } from '@flow-cortex/api-client';
import { onlineManager } from '@tanstack/react-query';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { pollInterval } from './filmModel';
import { FilmPage } from './FilmPage';
import {
  film,
  FILM_ID,
  FILM_PATH,
  finishedFilm,
  NONE,
  scene,
  shotScene,
  triedScene,
} from './filmTestKit';

const CHECKS = `POST ${FILM_PATH}/checks`;
const RESHOOT = `POST ${FILM_PATH}/scenes/reshoot`;
const TAKE = `PUT ${FILM_PATH}/scenes/s1/take`;
const DIRECTION = 'Trong cảnh chỉ có Mây, đúng như hình mở đầu, từ đầu đến cuối.';
const REBUILD = 'Rebuilding the film after that is charged separately.';

interface Sign {
  readonly state: string;
  readonly findings?: readonly string[];
  readonly direction?: string;
}

/** As the server sends it, also with a code this page does not know. */
const sign = ({ state, findings = [], direction = NONE }: Sign) =>
  ({ state, findings, direction }) as NonNullable<FilmTake['check']>;

/** The scene with the result of its take in use, or of the take with this number. */
const checked = (shot: FilmScene, result: Sign, number?: number): FilmScene => ({
  ...shot,
  takes: shot.takes.map((take) =>
    (number === undefined ? take.inUse : take.number === number)
      ? { ...take, check: sign(result) }
      : take,
  ),
});
const crowded: Sign = { state: 'PROBLEM', findings: ['EXTRA_PEOPLE'], direction: DIRECTION };
const both = (first: Sign, second: Sign, over: Partial<Film> = {}) =>
  finishedFilm({
    scenes: [checked(shotScene(1), first), checked(shotScene(2), second)],
    ...over,
  });
const checking = both({ state: 'CHECKING' }, { state: 'CHECKING' });

/** `read` gives the film of a read, `null` for one that is gone or `lost` for a read that fails. */
function open(read: () => Film | null | 'lost', routes: Record<string, Handler> = {}) {
  const calls = stubApi({
    [`GET ${FILM_PATH}`]: () => {
      const body = read();
      if (body === 'lost') return { status: 502 };
      return body ? { status: 200, body } : { status: 404, body: { status: 404 } };
    },
    ...routes,
  });
  const { queryClient } = renderRoute('/films/:id', '/films/f1', <FilmPage />);
  /** What a later read brings. */
  const show = (next: Film) =>
    act(() => {
      queryClient.setQueryData(['films', FILM_ID], next);
    });
  const sent = () => calls.filter((call) => call.method !== 'GET');
  const reads = () => calls.filter((call) => call.method === 'GET' && call.path === FILM_PATH);
  return { sent, reads, show, user: userEvent.setup() };
}

type User = ReturnType<typeof userEvent.setup>;
const openMenu = async (user: User) =>
  user.click(await screen.findByRole('button', { name: 'More actions' }));
const offer = () => screen.queryByRole('menuitem', { name: /^Check the shot scenes · free/ });
const pressCheck = async (user: User) => {
  await openMenu(user);
  await user.click(screen.getByRole('menuitem', { name: /^Check the shot scenes · free/ }));
};
const strip = (n = 1) =>
  within(screen.getByRole('list', { name: 'Scenes' })).getByRole('button', {
    name: new RegExp(`^Scene ${n}`),
  });
const suggested = () => screen.queryByRole('button', { name: /Shoot again as suggested scene 1/ });
const again = () => screen.getByRole('button', { name: /one more time scene 1/ });
/** The request was answered and the film read after it. */
const answered = () =>
  waitFor(() => expect(screen.queryByText('Sending your request.')).toBeNull());
/** A route that answers when told to. */
function later() {
  let answer: (reply: { status: number; body?: unknown }) => void = () => {};
  const route: Handler = () => new Promise((resolve) => (answer = resolve));
  return { route, answer: (status: number, body: Film) => act(() => answer({ status, body })) };
}

afterEach(() => {
  onlineManager.setOnline(true);
});

describe('the press for a check', () => {
  it('is free and says what is sent to whom', async () => {
    const { user } = open(() => finishedFilm({ checkable: 2 }));

    await openMenu(user);

    expect(offer()).toHaveTextContent(/4 pictures from each clip/);
    expect(offer()).toHaveTextContent(/sent to an outside AI provider/);
  });

  it.each([
    ['a finished film without a clip to check', finishedFilm()],
    ['a film not finished', film({ checkable: 1 })],
  ])('is not offered for %s', async (_, shown) => {
    const { user } = open(() => shown);

    await openMenu(user);

    expect(screen.getByRole('menuitem', { name: 'Rename' })).toBeInTheDocument();
    expect(offer()).toBeNull();
  });

  it('is one request without a price, and each scene says that it is checked', async () => {
    let current = finishedFilm({ checkable: 2 });
    const { sent, user } = open(() => current, {
      [CHECKS]: () => {
        current = checking;
        return { status: 202, body: current };
      },
    });

    await pressCheck(user);

    await waitFor(() => expect(strip(1)).toHaveTextContent('Checking'));
    expect(strip(2)).toHaveTextContent('Checking');
    expect(sent()).toHaveLength(1);
    expect(sent()[0]).toMatchObject({ method: 'POST', path: `${FILM_PATH}/checks` });
    expect(sent()[0]?.body).toBeUndefined();
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it.each([
    [409, 'FILM_ACTION_NOT_OFFERED', 'Not in this state.'],
    [429, 'FILM_CHECKS_PER_DAY', 'Over the limit of the day.'],
    [503, undefined, 'No checks right now.'],
  ])('refused with %i is told, and the film is read', async (status, code, detail) => {
    const { reads, user } = open(() => finishedFilm({ checkable: 2 }), {
      [CHECKS]: { status, body: { status, code, detail } },
    });
    await screen.findByRole('button', { name: 'More actions' });
    const before = reads().length;

    await pressCheck(user);

    expect(await screen.findByRole('alert')).toHaveTextContent(detail);
    expect(reads().length).toBeGreaterThan(before);
  });

  it('says that the film is gone when it is', async () => {
    let current: Film | null = finishedFilm({ checkable: 2 });
    const { user } = open(() => current, {
      [CHECKS]: () => {
        current = null;
        return { status: 404, body: { status: 404 } };
      },
    });

    await pressCheck(user);

    expect(await screen.findByText('There is no such film.')).toBeInTheDocument();
  });

  it('says that a request that never arrived did not go through', async () => {
    const { user } = open(() => finishedFilm({ checkable: 2 }), {
      [CHECKS]: () => Promise.reject(new TypeError('Failed to fetch')),
    });

    await pressCheck(user);

    expect(await screen.findByRole('alert')).toHaveTextContent(/did not go through/);
  });

  it.each([
    { status: 502 },
    { status: 503, body: { status: 503, detail: 'No checks right now.' } },
  ])(
    'is not called failed after a lost answer when the check runs, nor later: $status',
    async (reply) => {
      let current = finishedFilm({ checkable: 2 });
      const { show, user } = open(() => current, {
        [CHECKS]: () => {
          current = checking;
          return reply;
        },
      });

      await pressCheck(user);
      await waitFor(() => expect(strip()).toHaveTextContent('Checking'));
      await answered();
      expect(screen.queryByRole('alert')).toBeNull();

      // The round ends with a clip that can be asked for again.
      show(both({ state: 'CLEAR' }, { state: 'UNKNOWN' }, { checkable: 1 }));
      await waitFor(() => expect(strip(2)).toHaveTextContent('Could not be checked'));
      expect(screen.queryByRole('alert')).toBeNull();
    },
  );

  it('is not known to have arrived when the read fails too, until the next press', async () => {
    let current: Film | 'lost' = finishedFilm({ checkable: 2 });
    let reply: { status: number; body?: unknown } = { status: 502 };
    const { user } = open(() => current, {
      [CHECKS]: () => {
        current = reply.status === 502 ? 'lost' : checking;
        return reply;
      },
    });

    await pressCheck(user);
    expect(await screen.findByRole('alert')).toHaveTextContent(/not known whether/);
    await answered();

    reply = { status: 202, body: checking };
    await pressCheck(user);
    await waitFor(() => expect(strip()).toHaveTextContent('Checking'));
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('is told at once while offline, and not kept to be sent later', async () => {
    const { sent, user } = open(() => finishedFilm({ checkable: 2 }), {
      [CHECKS]: () => Promise.reject(new TypeError('Failed to fetch')),
    });
    await openMenu(user);
    act(() => onlineManager.setOnline(false));

    await user.click(screen.getByRole('menuitem', { name: /^Check the shot scenes · free/ }));

    expect(await screen.findByRole('alert')).toHaveTextContent(/not known whether/);
    expect(sent()).toHaveLength(1);
  });

  it('is said to be on its way, and no other press is sent meanwhile', async () => {
    let current = finishedFilm({ checkable: 2 });
    const { route, answer } = later();
    const { sent, user } = open(() => current, { [CHECKS]: route });

    await pressCheck(user);

    expect(await screen.findByText('Sending your request.')).toHaveAttribute('role', 'status');
    expect(again()).toHaveAttribute('aria-disabled', 'true');
    await user.click(again());
    expect(sent()).toHaveLength(1);

    current = checking;
    answer(202, checking);
    await waitFor(() => expect(strip()).toHaveTextContent('Checking'));
    await answered();
    expect(again()).toHaveAttribute('aria-disabled', 'false');
  });

  it('waits while another press is sent', async () => {
    const { route, answer } = later();
    const { sent, user } = open(() => finishedFilm({ checkable: 2 }), { [RESHOOT]: route });
    await screen.findByRole('list', { name: 'Takes' });

    await user.click(again());
    await openMenu(user);

    expect(offer()).toHaveAttribute('aria-disabled', 'true');
    await user.click(screen.getByRole('menuitem', { name: /^Check the shot scenes · free/ }));
    expect(sent()).toHaveLength(1);

    const waiting = shotScene(1, 1, 1, { state: 'PENDING', retryCredits: NONE });
    answer(202, finishedFilm({ scenes: [waiting, shotScene(2)], checkable: 1 }));
    await waitFor(() => expect(strip()).toHaveTextContent('Waiting to be shot again'));
  });

  it('does not put its answer over a film read later', async () => {
    let current: Film | 'lost' = finishedFilm({ checkable: 2 });
    const { route, answer } = later();
    const { show, user } = open(() => current, { [CHECKS]: route });
    await pressCheck(user);
    await screen.findByText('Sending your request.');

    show({ ...checking, spentCredits: 500 });
    await screen.findByText('Spent: 500 credits');
    current = 'lost';
    answer(202, checking);

    await answered();
    expect(screen.getByText('Spent: 500 credits')).toBeInTheDocument();
  });

  it('says so when nothing was left to check', async () => {
    let current = finishedFilm({ checkable: 2 });
    const { user } = open(() => current, {
      [CHECKS]: () => {
        current = both({ state: 'CLEAR' }, { state: 'CLEAR' });
        return { status: 202, body: current };
      },
    });

    await pressCheck(user);

    expect(await screen.findByText('There is no clip left to check.')).toBeInTheDocument();
  });
});

describe('the result of a clip', () => {
  it.each([
    ['CHECKING', 'Checking', 'This clip is being checked.'],
    [
      'CLEAR',
      'Nothing found',
      'Nothing was found in the 4 pictures looked at. You should still watch the whole clip.',
    ],
    [
      'UNKNOWN',
      'Could not be checked',
      'This clip could not be checked. Please watch it yourself.',
    ],
    // From a newer server.
    ['PAUSED', 'Could not be checked', 'This clip could not be checked. Please watch it yourself.'],
  ])('%s is told in the strip and at the take, without a press', async (state, word, sentence) => {
    open(() => both({ state }, { state: 'CLEAR' }));

    const takes = await screen.findByRole('list', { name: 'Takes' });
    expect(within(takes).getByText(sentence)).toBeInTheDocument();
    expect(strip()).toHaveTextContent(word);
    expect(suggested()).toBeNull();
  });

  it('is not there for a film from before, and "not checked" only beside a result', async () => {
    const card = scene(3, { cardText: 'Sáng hôm sau', clip: { ...shotScene(3).clip, tries: 0 } });
    const { show } = open(() => finishedFilm({ checkable: 2 }));
    await screen.findByRole('list', { name: 'Takes' });
    expect(strip(1)).not.toHaveTextContent('Not checked');

    show(
      finishedFilm({
        scenes: [checked(shotScene(1), { state: 'CLEAR' }), shotScene(2), card],
        checkable: 1,
      }),
    );

    await waitFor(() => expect(strip(2)).toHaveTextContent('Not checked'));
    expect(strip(3)).not.toHaveTextContent('Not checked');
  });

  it('stays with its take and comes back with it', async () => {
    const before = checked(shotScene(1, 2), { ...crowded, direction: NONE }, 1);
    const after = checked(shotScene(1, 2, 1), crowded, 1);
    const withFirst = (first: FilmScene) => finishedFilm({ scenes: [first, shotScene(2)] });
    const { user } = open(() => withFirst(before), {
      [TAKE]: { status: 200, body: withFirst(after) },
    });
    const items = within(await screen.findByRole('list', { name: 'Takes' })).getAllByRole(
      'listitem',
    );
    expect(items[0]).toHaveTextContent(/Possible problem: people other than/);
    expect(items[1]).not.toHaveTextContent('Possible problem');
    expect(strip()).not.toHaveTextContent('Possible problem');
    expect(suggested()).toBeNull();

    await user.click(screen.getByRole('button', { name: /^Use take 1/ }));

    await waitFor(() => expect(strip()).toHaveTextContent('Possible problem'));
    expect(suggested()).toBeInTheDocument();
  });
});

describe('a possible problem', () => {
  const withFirst = (first: FilmScene, over: Partial<Film> = {}) =>
    finishedFilm({ scenes: [first, shotScene(2)], ...over });

  it('names every finding, with one direction, one price and the price of the rebuild', async () => {
    const two = { ...crowded, findings: ['EXTRA_PEOPLE', 'PANELS_OR_CUT'] };
    open(() => withFirst(checked(shotScene(1), two)));

    expect(
      await screen.findByText(
        'Possible problem: people other than the characters of the scene; a split picture or a cut to another shot.',
      ),
    ).toBeInTheDocument();
    expect(screen.getByText(DIRECTION)).toHaveAttribute('lang', 'vi');
    expect(
      screen.getAllByRole('button', { name: /Shoot again as suggested scene 1/ }),
    ).toHaveLength(1);
    expect(suggested()).toHaveTextContent('270');
    expect(screen.getByText(REBUILD)).toBeInTheDocument();
  });

  it('sends exactly the direction shown, with the tries seen and the price, once', async () => {
    const first = checked(shotScene(1, 2), crowded);
    const waiting = { state: 'PENDING', retryCredits: NONE } as const;
    const again = checked(shotScene(1, 2, 2, waiting), { ...crowded, direction: NONE });
    const { sent, user } = open(() => withFirst(first), {
      [RESHOOT]: { status: 202, body: withFirst(again) },
    });
    const field = await screen.findByRole('textbox', { name: /Direction for the new take/ });
    await user.clear(field);
    await user.type(field, 'Slower');
    const button = await screen.findByRole('button', { name: /Shoot again as suggested scene 1/ });

    await user.dblClick(button);

    await waitFor(() => expect(strip()).toHaveTextContent('Waiting to be shot again'));
    expect(sent().map((call) => call.body)).toEqual([
      { scenes: [{ sceneId: 's1', after: 2, note: DIRECTION }], credits: 270 },
    ]);
    expect(suggested()).toBeNull();
    expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
    // What the member typed was not sent, so it stays.
    expect(field).toHaveValue('Slower');
  });

  it('shows the new price a press was refused with, and sends that one next', async () => {
    const first = withFirst(checked(shotScene(1), crowded));
    const waiting = shotScene(1, 1, 1, { state: 'PENDING', retryCredits: NONE });
    let refused = false;
    const { sent, user } = open(() => first, {
      [RESHOOT]: () => {
        if (refused) return { status: 202, body: withFirst(waiting) };
        refused = true;
        return { status: 409, body: { status: 409, code: 'FILM_PRICE_CHANGED', credits: 300 } };
      },
    });

    await user.click(await screen.findByRole('button', { name: /Shoot again as suggested/ }));

    await waitFor(() => expect(suggested()).toHaveTextContent('300'));
    await waitFor(() => expect(suggested()).toHaveAttribute('aria-disabled', 'false'));
    await user.click(screen.getByRole('button', { name: /Shoot again as suggested/ }));

    await waitFor(() => expect(strip()).toHaveTextContent('Waiting to be shot again'));
    const scenes = [{ sceneId: 's1', after: 1, note: DIRECTION }];
    expect(sent().map((call) => call.body)).toEqual([
      { scenes, credits: 270 },
      { scenes, credits: 300 },
    ]);
  });

  it.each([
    ['waits', shotScene(1, 1, 1, { state: 'PENDING', retryCredits: NONE }), {}],
    ['is shot again', shotScene(1, 1, 1, { state: 'RUNNING', retryCredits: NONE }), {}],
    ['has a change being drawn', triedScene({ state: 'RUNNING' }), {}],
    ['has no price', shotScene(1, 1, 1, { retryCredits: NONE }), {}],
    [
      'is put together',
      shotScene(1, 1, 1, { retryCredits: NONE }),
      { status: 'FINISHING', choosable: false },
    ],
  ] as const)('has no press of its own while the scene %s', async (_, shot, over) => {
    open(() => withFirst(checked(shot, crowded), over));

    expect(await screen.findByText(/^Possible problem: people/)).toBeInTheDocument();
    expect(suggested()).toBeNull();
    expect(screen.queryByText(REBUILD)).toBeNull();
  });

  it('without a direction points at the press for another take', async () => {
    open(() => withFirst(checked(shotScene(1), { state: 'PROBLEM', findings: ['NO_PICTURE'] })));

    expect(
      await screen.findByText('Possible problem: the clip has almost no picture.'),
    ).toBeInTheDocument();
    expect(screen.getByText(/press “Shoot one more time” below/)).toHaveTextContent(REBUILD);
    expect(suggested()).toBeNull();
    expect(screen.getByRole('button', { name: /one more time scene 1/ })).toHaveTextContent('270');
  });

  it.each([[['MELTED']], [[]]])('is told in general for the findings %j', async (findings) => {
    open(() => withFirst(checked(shotScene(1), { state: 'PROBLEM', findings })));

    expect(
      await screen.findByText('Possible problem: something in the clip looks unusual.'),
    ).toBeInTheDocument();
    expect(strip()).toHaveTextContent('Possible problem');
  });
});

describe('a round of checks', () => {
  it('keeps a finished film read until no clip is being checked', () => {
    const replaced = checked(shotScene(1, 2), { state: 'CHECKING' }, 1);

    expect(pollInterval(checking)).toBe(4000);
    expect(pollInterval(finishedFilm({ scenes: [replaced, shotScene(2)] }))).toBe(4000);
    expect(pollInterval(both({ state: 'CLEAR' }, { state: 'UNKNOWN' }))).toBe(false);
  });

  it.each([
    [
      crowded,
      { state: 'UNKNOWN' },
      'The check is finished. Scenes with a possible problem: 1. Scenes that could not be checked: 1.',
    ],
    [
      { state: 'CLEAR' },
      { state: 'CLEAR' },
      'The check is finished. Nothing was found in the pictures looked at.',
    ],
  ] satisfies [Sign, Sign, string][])(
    'is announced once, at its end: %#',
    async (first, second, sentence) => {
      const { show } = open(() => checking);
      await screen.findByRole('list', { name: 'Takes' });

      show(both(first, { state: 'CHECKING' }));
      await waitFor(() => expect(strip()).not.toHaveTextContent('Checking'));
      expect(screen.queryByText(/The check is finished/)).toBeNull();

      show(both(first, second));
      const said = await screen.findByText(sentence);
      expect(said).toHaveAttribute('role', 'status');

      // A screen reader reads the line again when it is written again.
      const written: MutationRecord[] = [];
      const watch = new MutationObserver((records) => written.push(...records));
      watch.observe(said, { childList: true, characterData: true, subtree: true });
      show(both(first, second, { spentCredits: 999 }));
      await screen.findByText('Spent: 999 credits');
      watch.disconnect();
      expect(written).toEqual([]);
      expect(screen.getByText(sentence)).toBe(said);
    },
  );

  it('does not call a film clear with a clip that was not checked', async () => {
    const { show } = open(() => checking);
    await screen.findByRole('list', { name: 'Takes' });

    // The first scene was shot again meanwhile: its result stays with the earlier take.
    const again = checked(shotScene(1, 2), { state: 'CLEAR' }, 1);
    const second = checked(shotScene(2), { state: 'CLEAR' });
    show(finishedFilm({ scenes: [again, second], checkable: 1 }));

    expect(
      await screen.findByText('The check is finished. Scenes not checked: 1.'),
    ).toBeInTheDocument();
  });

  it('that ended before the page was opened is not announced', async () => {
    open(() => both(crowded, { state: 'CLEAR' }));

    await screen.findByRole('list', { name: 'Takes' });
    expect(strip()).toHaveTextContent('Possible problem');
    expect(screen.queryByText(/The check is finished/)).toBeNull();
  });
});
