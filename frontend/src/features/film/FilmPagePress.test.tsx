import type { Film, FilmItem } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type FakeReply, type Handler } from '../../test/fakeApi';
import { FilmPage } from './FilmPage';
import {
  failedAlone,
  film,
  FILM_ID,
  FILM_PATH,
  NONE,
  redoableFilm,
  redoableScene,
  scene,
  shootingWithAFailure,
} from './filmTestKit';

const SHOOT = `POST ${FILM_PATH}/shoot`;
const SHOOTING = film({ status: 'SHOOTING', offers: [] });

/** `read` gives the film of a read, or `null` for a read that fails. */
function open(read: () => Film | null, shoot: Handler) {
  const calls = stubApi({
    [`GET ${FILM_PATH}`]: () => {
      const body = read();
      return body ? { status: 200, body } : { status: 502 };
    },
    [SHOOT]: shoot,
  });
  const { queryClient } = renderRoute('/films/:id', '/films/f1', <FilmPage />);
  /** What the page's own timer does. */
  const readAgain = () => act(() => queryClient.refetchQueries());
  return { calls, readAgain, user: userEvent.setup() };
}

const button = () => screen.findByRole('button', { name: /Shoot 12 seconds/ });
const gone = () =>
  waitFor(() => expect(screen.queryByRole('button', { name: /Shoot 12 seconds/ })).toBeNull());
const posts = (calls: { method: string; body: unknown }[]) =>
  calls.filter((call) => call.method === 'POST').map((call) => call.body);
const refusal = (credits: number | null) => ({
  status: 409,
  body: { status: 409, code: 'FILM_PRICE_CHANGED', credits },
});

describe('FilmPage presses', () => {
  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it('sends the price of the button once on a double press', async () => {
    let answer: (reply: { status: number; body: Film }) => void = () => {};
    const { calls, user } = open(
      () => film(),
      () => new Promise((resolve) => (answer = resolve)),
    );
    const shoot = await button();

    await user.click(shoot);
    await user.click(shoot);
    answer({ status: 202, body: SHOOTING });

    await gone();
    expect(posts(calls)).toEqual([{ credits: 540 }]);
  });

  it('shows a changed price and waits for a new press', async () => {
    let price = 540;
    const { calls, user } = open(
      () => film({ offers: [{ action: 'SHOOT', credits: price }] }),
      () => {
        price = 600;
        return { status: 409, body: { status: 409, code: 'FILM_PRICE_CHANGED' } };
      },
    );

    await user.click(await button());

    expect(await screen.findByRole('alert')).toHaveTextContent(/price changed/i);
    await waitFor(async () => expect(await button()).toHaveTextContent('600'));
    expect(posts(calls)).toHaveLength(1);
  });

  it('reads the film after a lost answer and offers no retry when the work started', async () => {
    let current = film();
    const { calls, user } = open(
      () => current,
      () => {
        current = SHOOTING;
        return { status: 502 };
      },
    );

    await user.click(await button());

    await gone();
    expect(screen.queryByRole('alert')).toBeNull();
    expect(posts(calls)).toHaveLength(1);
  });

  it('says once that it failed when the work did not start', async () => {
    const { calls, user } = open(() => film(), { status: 502 });

    await user.click(await button());

    expect(await screen.findByRole('alert')).toHaveTextContent(/did not go through/);
    expect(await button()).not.toHaveAttribute('aria-disabled', 'true');
    expect(posts(calls)).toHaveLength(1);
  });

  it('drops the message of a lost answer once a later read shows the shoot', async () => {
    let current = film();
    const { readAgain, user } = open(() => current, { status: 502 });
    await user.click(await button());
    expect(await screen.findByRole('alert')).toHaveTextContent(/did not go through/);

    current = SHOOTING;
    await readAgain();

    await waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
  });

  it('says the outcome is unknown, not failed, when the read fails too', async () => {
    let current: Film | null = film();
    const { calls, readAgain, user } = open(
      () => current,
      () => {
        current = null;
        return { status: 502 };
      },
    );

    await user.click(await button());

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(/not known whether/);
    expect(alert).not.toHaveTextContent(/did not go through/);
    current = SHOOTING;
    await readAgain();
    await waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
    expect(posts(calls)).toHaveLength(1);
  });

  it('keeps reading a resting film while the outcome of a press is unknown', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let current: Film | null = film({
      status: 'FAILED',
      offers: [{ action: 'RESUME', credits: 270 }],
    });
    stubApi({
      [`GET ${FILM_PATH}`]: () => (current ? { status: 200, body: current } : { status: 502 }),
      [`POST ${FILM_PATH}/resume`]: () => {
        current = null;
        return { status: 502 };
      },
    });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    await user.click(await screen.findByRole('button', { name: /Continue/ }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/not known whether/);

    current = film({ status: 'DRAFTING', offers: [] });
    await act(() => vi.advanceTimersByTimeAsync(4000));

    await waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
  });

  it('ends a press after 60 seconds and reads the film instead of sending again', async () => {
    const limit = new AbortController();
    const timeout = vi.spyOn(AbortSignal, 'timeout').mockReturnValue(limit.signal);
    const { calls, user } = open(
      () => film(),
      () => new Promise(() => {}),
    );
    const answered = globalThis.fetch;
    vi.stubGlobal('fetch', (input: string, init?: RequestInit) =>
      Promise.race([
        answered(input, init),
        new Promise<Response>((_, reject) =>
          init?.signal?.addEventListener('abort', () => reject(new Error('timed out'))),
        ),
      ]),
    );
    await user.click(await button());
    await waitFor(() => expect(posts(calls)).toHaveLength(1));

    act(() => limit.abort());

    expect(await screen.findByRole('alert')).toHaveTextContent(/did not go through/);
    expect(await button()).not.toHaveAttribute('aria-busy', 'true');
    expect(timeout).toHaveBeenCalledWith(60_000);
    expect(posts(calls)).toHaveLength(1);
  });

  it('shows the price of the refusal and agrees to it, although a read has the old one', async () => {
    let presses = 0;
    const { calls, readAgain, user } = open(
      () => film(),
      () => (presses++ === 0 ? refusal(600) : { status: 202, body: SHOOTING }),
    );

    await user.click(await button());
    await screen.findByRole('alert');
    await readAgain();
    expect(await button()).toHaveTextContent('600');
    await user.click(await button());

    await gone();
    expect(posts(calls)).toEqual([{ credits: 540 }, { credits: 600 }]);
  });

  it('waits when the refusal knows no price', async () => {
    const { calls, user } = open(() => film(), refusal(null));

    await user.click(await button());
    await screen.findByRole('alert');

    expect(await button()).toHaveAttribute('aria-disabled', 'true');
    expect(await button()).not.toHaveTextContent(/credits/);
    await user.click(await button());
    expect(posts(calls)).toHaveLength(1);
  });

  it('takes the price of the read again once the film changed', async () => {
    let current = film();
    const { readAgain, user } = open(() => current, refusal(600));
    await user.click(await button());
    await screen.findByRole('alert');
    expect(await button()).toHaveTextContent('600');

    current = film({ spentCredits: 150 });
    await readAgain();

    await waitFor(async () => expect(await button()).toHaveTextContent('540'));
  });

  it('takes the price of the read again after a minute', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    open(() => film(), refusal(600));
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    await user.click(await button());
    await screen.findByRole('alert');
    expect(await button()).toHaveTextContent('600');

    await act(() => vi.advanceTimersByTimeAsync(60_000));

    await waitFor(async () => expect(await button()).toHaveTextContent('540'));
  });

  /** A film at rest, which the page does not read by itself, refusing its resume. */
  async function refusedAtRest(credits: number | null) {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const server = { price: 270 };
    stubApi({
      [`GET ${FILM_PATH}`]: () => ({
        status: 200,
        body: film({ status: 'FAILED', offers: [{ action: 'RESUME', credits: server.price }] }),
      }),
      [`POST ${FILM_PATH}/resume`]: refusal(credits),
    });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    const resume = () => screen.findByRole('button', { name: /Continue/ });
    await user.click(await resume());
    await screen.findByRole('alert');
    await waitFor(async () => expect(await resume()).not.toHaveAttribute('aria-busy', 'true'));
    return { server, resume };
  }

  it('reads a resting film again before the refused price ends', async () => {
    const { server, resume } = await refusedAtRest(300);
    server.price = 300;

    await act(() => vi.advanceTimersByTimeAsync(64_000));

    await waitFor(async () => expect(await resume()).toHaveTextContent('300'));
  });

  it('keeps reading a resting film while a refused price has no value', async () => {
    const { server, resume } = await refusedAtRest(null);
    expect(await resume()).toHaveAttribute('aria-disabled', 'true');
    server.price = 300;

    await act(() => vi.advanceTimersByTimeAsync(4000));

    await waitFor(async () => expect(await resume()).toHaveTextContent('300'));
  });

  it('says nothing when a lost press was carried out and its item failed again', async () => {
    let current = film();
    const { calls, user } = open(
      () => current,
      () => {
        current = film({ spentCredits: 400 });
        return { status: 502 };
      },
    );

    await user.click(await button());

    await waitFor(async () => expect(await button()).not.toHaveAttribute('aria-busy', 'true'));
    expect(screen.queryByRole('alert')).toBeNull();
    expect(posts(calls)).toHaveLength(1);
  });

  it('shows only the credit message when the balance is too low', async () => {
    const { user } = open(() => film(), {
      status: 402,
      body: { code: 'INSUFFICIENT_CREDITS', balance: 40, required: 540, shortfall: 500 },
    });

    await user.click(await button());

    expect(await screen.findByRole('alert')).toHaveTextContent('500');
    expect(screen.getByRole('link', { name: 'Add credits' })).toHaveAttribute(
      'href',
      '/billing/topup',
    );
  });
});

describe('FilmPage re-shoot of one scene', () => {
  const RESHOOT = `POST ${FILM_PATH}/scenes/reshoot`;
  const reshooting = shootingWithAFailure({
    scenes: [
      scene(1, { clip: { state: 'PENDING', tries: 1, behind: false } }),
      scene(2, { clip: { state: 'RUNNING', tries: 1, behind: false } }),
    ],
  });
  const again = () => screen.findByRole('button', { name: /Shoot scene 1 again/ });
  const sceneButton = () =>
    within(screen.getByRole('list', { name: 'Scenes' })).getByRole('button', { name: /^Scene 1/ });

  async function openFailed(read: () => Film, reshoot: Handler) {
    const calls = stubApi({
      [`GET ${FILM_PATH}`]: () => ({ status: 200, body: read() }),
      [RESHOOT]: reshoot,
    });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);
    const user = userEvent.setup();
    await screen.findByRole('list', { name: 'Scenes' });
    await user.click(sceneButton());
    return { calls, user };
  }

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('sends that scene and its price once and keeps the focus and the scene', async () => {
    const timeout = vi.spyOn(AbortSignal, 'timeout');
    let answer: (reply: { status: number; body: Film }) => void = () => {};
    const { calls, user } = await openFailed(
      () => shootingWithAFailure(),
      () => new Promise((resolve) => (answer = resolve)),
    );
    const button = await again();
    expect(button).toHaveTextContent('270');
    expect(button).toHaveAccessibleDescription(/put together by itself/);

    await user.click(button);
    await user.click(button);
    expect(button).toHaveAttribute('aria-busy', 'true');
    answer({ status: 202, body: reshooting });

    await waitFor(() => expect(button).toHaveTextContent('Shooting scene 1 again'));
    expect(button).toHaveAttribute('aria-disabled', 'true');
    expect(button).toHaveFocus();
    expect(sceneButton()).toHaveAttribute('aria-pressed', 'true');
    expect(posts(calls)).toEqual([{ scenes: [{ sceneId: 's1', after: 1 }], credits: 270 }]);
    expect(timeout).toHaveBeenCalledWith(60_000);
  });

  it('keeps the failed scene chosen when the film rested on it', async () => {
    const resting = film({
      scenes: [scene(1), scene(2, { clip: failedAlone })],
      offers: [{ action: 'RESUME', credits: 270 }],
    });
    stubApi({
      [`GET ${FILM_PATH}`]: { status: 200, body: resting },
      [RESHOOT]: { status: 202, body: shootingWithAFailure() },
    });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: /Shoot scene 2 again/ }));

    await waitFor(() => expect(screen.queryByRole('button', { name: /Continue/ })).toBeNull());
    expect(screen.getByRole('heading', { level: 2, name: 'Scene 2' })).toBeInTheDocument();
  });

  it('shows the price of a refusal on the scene and agrees to it', async () => {
    let presses = 0;
    const { calls, user } = await openFailed(
      () => shootingWithAFailure(),
      () => (presses++ === 0 ? refusal(300) : { status: 202, body: reshooting }),
    );

    await user.click(await again());
    expect(await screen.findByRole('alert')).toHaveTextContent(/price changed/i);
    expect(await again()).toHaveTextContent('300');
    await waitFor(async () => expect(await again()).not.toHaveAttribute('aria-disabled', 'true'));
    await user.click(await again());

    await waitFor(() => expect(posts(calls)).toHaveLength(2));
    expect(posts(calls)[1]).toEqual({ scenes: [{ sceneId: 's1', after: 1 }], credits: 300 });
  });

  it('says nothing when a lost press was carried out', async () => {
    let current = shootingWithAFailure();
    const { calls, user } = await openFailed(
      () => current,
      () => {
        current = reshooting;
        return { status: 502 };
      },
    );
    const button = await again();

    await user.click(button);

    await waitFor(() => expect(button).toHaveTextContent('Shooting scene 1 again'));
    expect(screen.queryByRole('alert')).toBeNull();
    expect(posts(calls)).toHaveLength(1);
  });

  it('says that it failed when the scene stayed as it was, although the film moved on', async () => {
    let current = shootingWithAFailure();
    const { user } = await openFailed(
      () => current,
      () => {
        current = shootingWithAFailure({ spentCredits: 400 });
        return { status: 502 };
      },
    );

    await user.click(await again());

    expect(await screen.findByRole('alert')).toHaveTextContent(/did not go through/);
    await waitFor(async () => expect(await again()).not.toHaveAttribute('aria-disabled', 'true'));
  });
});

describe('FilmPage redo of one item', () => {
  const REDO = `POST ${FILM_PATH}/items/s1/redo`;
  const redrawing = redoableFilm({
    offers: [],
    scenes: [
      redoableScene(1, {
        picture: { state: 'RUNNING', url: 'https://files.test/s1.png', tries: 2, behind: false },
      }),
      redoableScene(2),
    ],
  });
  const redrawn = redoableFilm({
    scenes: [
      redoableScene(1, {
        picture: {
          state: 'DONE',
          url: 'https://files.test/s1b.png',
          tries: 2,
          retryCredits: 12,
          behind: false,
        },
      }),
      redoableScene(2),
    ],
  });
  const redraw = () => screen.findByRole('button', { name: /Draw the picture again scene 1/ });

  function openRedo(read: () => Film, redo: Handler, id = 's1') {
    const calls = stubApi({
      [`GET ${FILM_PATH}`]: () => ({ status: 200, body: read() }),
      [`POST ${FILM_PATH}/items/${id}/redo`]: redo,
    });
    const { queryClient } = renderRoute('/films/:id', '/films/f1', <FilmPage />);
    const readAgain = () => act(() => queryClient.refetchQueries());
    return { calls, readAgain, user: userEvent.setup() };
  }

  /** The film with `change` on the picture of scene 1 or on the sound of its line. */
  function withItem(item: 'picture' | 'line', change: Partial<FilmItem>, over: Partial<Film> = {}) {
    const first = redoableScene(1);
    const changed =
      item === 'picture'
        ? { ...first, picture: { ...first.picture, ...change } }
        : {
            ...first,
            lines: first.lines.map((line) => ({ ...line, sound: { ...line.sound, ...change } })),
          };
    return redoableFilm({ scenes: [changed, redoableScene(2)], ...over });
  }
  const READ_AGAIN = /Read again line of Mây, scene 1/;
  const NEVER_MADE = { state: 'FAILED', url: NONE, failureCode: 'image_refused' } as const;

  it('sends the note, the try seen and the price once and keeps the focus', async () => {
    let answer: (reply: { status: number; body: Film }) => void = () => {};
    const { calls, user } = openRedo(
      () => redoableFilm(),
      () => new Promise((resolve) => (answer = resolve)),
    );

    await user.type(await screen.findByRole('textbox', { name: /picture of scene 1/ }), 'Sáng hơn');
    const button = await redraw();
    expect(button).toHaveTextContent('12');
    await user.click(button);
    await user.click(button);
    answer({ status: 202, body: redrawing });

    await waitFor(() => expect(button).toHaveTextContent('Drawing the picture again'));
    expect(button).toHaveFocus();
    expect(button).toHaveAttribute('aria-disabled', 'true');
    expect(button).not.toHaveAttribute('aria-pressed');
    expect(posts(calls)).toEqual([{ kind: 'PICTURE', note: 'Sáng hơn', after: 1, credits: 12 }]);
    // No other scene and no line shows it, and the shoot waits.
    expect(screen.getAllByText('Drawing')).toHaveLength(1);
    expect(screen.queryByText('This line is being read again.')).toBeNull();
    expect(screen.getByRole('button', { name: /Shoot 12 seconds/ })).toHaveAttribute(
      'aria-disabled',
      'true',
    );
  });

  it.each([
    [
      'picture',
      's1',
      /Draw the picture again scene 1/,
      'Drawing the picture again',
      'The picture of scene 1 was drawn again.',
    ],
    ['line', 'l1', READ_AGAIN, 'Reading again', 'The line of Mây, scene 1, was read again.'],
  ] as const)(
    'keeps the focus on the redo of a failed %s while it is made and after',
    async (item, id, name, making, said) => {
      let current = withItem(item, NEVER_MADE, { offers: [] });
      const { readAgain, user } = openRedo(
        () => current,
        () => {
          const running = { state: 'RUNNING', url: NONE, tries: 2, retryCredits: NONE } as const;
          current = withItem(item, running, { status: 'DRAFTING', offers: [] });
          return { status: 202, body: current };
        },
        id,
      );
      const button = await screen.findByRole('button', { name });

      await user.click(button);

      await waitFor(() => expect(button).toHaveTextContent(making));
      expect(button).toHaveAttribute('aria-disabled', 'true');
      expect(button).toHaveFocus();

      current = withItem(item, { tries: 2 });
      await readAgain();

      expect(await screen.findByText(said)).toBeInTheDocument();
      expect(button).toHaveAccessibleName(name);
      expect(button).toHaveFocus();
    },
  );

  it('shows a picture and a line never made with their reason and a redo each', async () => {
    const [first, second] = withItem('line', NEVER_MADE).scenes;
    const picture = { ...first!.picture, ...NEVER_MADE };
    const failed = redoableFilm({
      failureCode: 'image_refused',
      offers: [{ action: 'RESUME', credits: 15 }],
      scenes: [{ ...first!, picture }, second!],
    });
    openRedo(() => failed, { status: 500 });

    expect(await redraw()).toHaveTextContent('12 credits');
    expect(await redraw()).toHaveAttribute('aria-disabled', 'false');
    const reread = screen.getByRole('button', { name: READ_AGAIN });
    expect(reread).toHaveTextContent('3 credits');
    expect(reread).toHaveAttribute('aria-disabled', 'false');
    const panel = within(screen.getByRole('tabpanel'));
    expect(panel.getAllByText('The AI service refused this content.')).toHaveLength(2);
    const strip = within(screen.getByRole('list', { name: 'Scenes' }));
    expect(strip.getByRole('button', { name: /^Scene 1/ })).toHaveTextContent('Not drawn');
    expect(screen.queryByRole('button', { name: /^Shoot/ })).toBeNull();
  });

  it('waits while the press of the shoot is on its way', async () => {
    const calls = stubApi({
      [`GET ${FILM_PATH}`]: { status: 200, body: redoableFilm() },
      [SHOOT]: () => new Promise(() => {}),
      [REDO]: { status: 202, body: redrawing },
    });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);
    const user = userEvent.setup();

    await user.click(await button());
    const waiting = await redraw();
    await waitFor(() => expect(waiting).toHaveAttribute('aria-disabled', 'true'));
    await user.click(waiting);

    expect(posts(calls)).toEqual([{ credits: 540 }]);
  });

  it('announces a second redo with the same words again', async () => {
    let tries = 1;
    const { calls, user } = openRedo(
      () => withItem('picture', { tries }),
      () => {
        tries += 1;
        return { status: 202, body: withItem('picture', { tries }) };
      },
    );
    const said = () => screen.getByText('The picture of scene 1 was drawn again.');

    await user.click(await redraw());
    await waitFor(() => expect(said()).toBeInTheDocument());
    const first = said();
    await waitFor(async () => expect(await redraw()).toHaveAttribute('aria-disabled', 'false'));
    await user.click(await redraw());

    // A new node is read out, although its words are those of the last one.
    await waitFor(() => expect(said()).not.toBe(first));
    expect(posts(calls)).toMatchObject([{ after: 1 }, { after: 2 }]);
  });

  it.each([
    ['FILM_ITEM_RUNNING', 'This is being made already. Wait until it is done, then try again.'],
    ['FILM_BUSY', 'The film is busy with other changes. Try again in a moment.'],
    ['FILM_ACTION_NOT_OFFERED', 'This is not possible for the film as it stands. Reload the page.'],
  ])('says a refusal with %s in one sentence and reads the film', async (code, detail) => {
    const { calls, user } = openRedo(() => redoableFilm(), {
      status: 409,
      body: { status: 409, code, detail },
    });

    await user.click(await redraw());

    expect((await screen.findByRole('alert')).textContent).toBe(detail);
    await waitFor(() =>
      expect(calls.filter((call) => call.path === FILM_PATH).length).toBeGreaterThan(1),
    );
    expect(posts(calls)).toHaveLength(1);
  });

  it('hands the focus to the title when the redo is no longer offered', async () => {
    let current = redoableFilm();
    const { user } = openRedo(
      () => current,
      () => {
        current = SHOOTING;
        const detail = 'This is not possible for the film as it stands. Reload the page.';
        return { status: 409, body: { status: 409, code: 'FILM_ACTION_NOT_OFFERED', detail } };
      },
    );

    await user.click(await redraw());

    await waitFor(() =>
      expect(screen.queryByRole('button', { name: /Draw the picture again/ })).toBeNull(),
    );
    expect(screen.getByRole('alert')).toHaveTextContent(/not possible for the film as it stands/);
    await waitFor(() => expect(screen.getByRole('heading', { level: 1 })).toHaveFocus());
  });

  it('shows only the credit message when the balance is too low for it', async () => {
    const { calls, user } = openRedo(() => redoableFilm(), {
      status: 402,
      body: { code: 'INSUFFICIENT_CREDITS', balance: 4, required: 12, shortfall: 8 },
    });

    await user.click(await redraw());

    expect(await screen.findByRole('alert')).toHaveTextContent(/^Not enough credits: you have 4,/);
    expect(screen.getByRole('link', { name: 'Add credits' })).toBeInTheDocument();
    expect(posts(calls)).toHaveLength(1);
  });

  it('says once that it failed when it is not found while the film still reads', async () => {
    const { calls, user } = openRedo(() => redoableFilm(), { status: 404, body: { status: 404 } });

    await user.click(await redraw());

    // `findByRole` also fails on a second one.
    expect(await screen.findByRole('alert')).toHaveTextContent(/did not go through/);
    expect(screen.getByRole('list', { name: 'Scenes' })).toBeInTheDocument();
    expect(posts(calls)).toHaveLength(1);
  });

  it('shows that the film is gone, with nothing to press again', async () => {
    let gone = false;
    stubApi({
      [`GET ${FILM_PATH}`]: () => (gone ? { status: 404 } : { status: 200, body: redoableFilm() }),
      [REDO]: () => {
        gone = true;
        return { status: 404, body: { status: 404 } };
      },
    });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);

    await userEvent.setup().click(await redraw());

    expect(await screen.findByText('There is no such film.')).toBeInTheDocument();
    expect(screen.queryByRole('button')).toBeNull();
  });

  it('is not undone by a read that began before it and ends after it', async () => {
    let reads = 0;
    let late: (reply: FakeReply) => void = () => {};
    stubApi({
      [`GET ${FILM_PATH}`]: () => {
        reads += 1;
        return reads === 1
          ? { status: 200, body: redoableFilm() }
          : new Promise<FakeReply>((resolve) => (late = resolve));
      },
      [REDO]: { status: 202, body: redrawing },
    });
    const { queryClient } = renderRoute('/films/:id', '/films/f1', <FilmPage />);
    const pressed = await redraw();
    act(() => {
      void queryClient.refetchQueries({ queryKey: ['films', FILM_ID] });
    });
    await waitFor(() => expect(reads).toBe(2));

    await userEvent.setup().click(pressed);
    await waitFor(() => expect(pressed).toHaveTextContent('Drawing the picture again'));
    await act(async () => {
      late({ status: 200, body: redoableFilm() });
      await new Promise((resolve) => setTimeout(resolve, 20));
    });

    expect(pressed).toHaveTextContent('Drawing the picture again');
  });

  it('announces a redo that was done although its answer was lost', async () => {
    let current = redoableFilm();
    const { calls, user } = openRedo(
      () => current,
      () => {
        current = redrawn;
        return { status: 502 };
      },
    );

    await user.click(await redraw());

    expect(await screen.findByText('The picture of scene 1 was drawn again.')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).toBeNull();
    expect(posts(calls)).toHaveLength(1);
  });

  it('announces a line that was read although its answer was lost', async () => {
    let current = redoableFilm();
    const { calls, user } = openRedo(
      () => current,
      () => {
        current = withItem('line', { tries: 2 });
        return { status: 502 };
      },
      'l1',
    );

    await user.click(await screen.findByRole('button', { name: READ_AGAIN }));

    expect(
      await screen.findByText('The line of Mây, scene 1, was read again.'),
    ).toBeInTheDocument();
    expect(screen.queryByRole('alert')).toBeNull();
    expect(posts(calls)).toHaveLength(1);
  });

  it('says that a lost redo did not go through when the item stayed as it was', async () => {
    const { calls, user } = openRedo(() => redoableFilm(), { status: 502 });

    await user.click(await redraw());

    expect(await screen.findByRole('alert')).toHaveTextContent(/did not go through/);
    await waitFor(async () => expect(await redraw()).toHaveAttribute('aria-disabled', 'false'));
    expect(posts(calls)).toHaveLength(1);
  });

  it('gives the redo of a line back after it was lost', async () => {
    const { calls, user } = openRedo(() => redoableFilm(), { status: 502 }, 'l1');
    const reread = await screen.findByRole('button', { name: READ_AGAIN });

    await user.click(reread);

    expect(await screen.findByRole('alert')).toHaveTextContent(/did not go through/);
    await waitFor(() => expect(reread).toHaveAttribute('aria-disabled', 'false'));
    expect(posts(calls)).toHaveLength(1);
  });

  it('shows the refused price on the button of that item', async () => {
    const { user } = openRedo(() => redoableFilm(), refusal(15));

    await user.click(await redraw());

    expect(await screen.findByRole('alert')).toHaveTextContent(/price changed/i);
    expect(await redraw()).toHaveTextContent('15');
    expect(screen.getByRole('button', { name: /Shoot 12 seconds/ })).toHaveTextContent('540');
  });

  it('changes the voice of a speaker for the price of the lines with another one', async () => {
    const VOICE = `PUT ${FILM_PATH}/speakers/c1/voice`;
    const calls = stubApi({
      [`GET ${FILM_PATH}`]: { status: 200, body: redoableFilm() },
      [VOICE]: { status: 202, body: redoableFilm() },
    });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);
    const user = userEvent.setup();
    await user.click(await screen.findByRole('tab', { name: 'Cast and places' }));

    await user.selectOptions(screen.getByRole('combobox', { name: /Voice of Mây/ }), 'Xuân Vĩnh');
    const button = screen.getByRole('button', { name: /Change the voice of lines: 2/ });
    expect(button).toHaveTextContent('6');
    await user.click(button);

    await waitFor(() =>
      expect(calls.filter((call) => call.method === 'PUT').map((call) => call.body)).toEqual([
        { voice: 'Xuân Vĩnh', credits: 6 },
      ]),
    );
  });
});
