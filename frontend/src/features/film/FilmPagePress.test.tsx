import type { Film } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { FilmPage } from './FilmPage';
import {
  failedAlone,
  film,
  FILM_PATH,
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

  function openRedo(read: () => Film, redo: Handler) {
    const calls = stubApi({
      [`GET ${FILM_PATH}`]: () => ({ status: 200, body: read() }),
      [REDO]: redo,
    });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);
    return { calls, user: userEvent.setup() };
  }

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
    expect(posts(calls)).toEqual([{ kind: 'PICTURE', note: 'Sáng hơn', after: 1, credits: 12 }]);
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

  it('says that a lost redo did not go through when the item stayed as it was', async () => {
    const { user } = openRedo(() => redoableFilm(), { status: 502 });

    await user.click(await redraw());

    expect(await screen.findByRole('alert')).toHaveTextContent(/did not go through/);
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
