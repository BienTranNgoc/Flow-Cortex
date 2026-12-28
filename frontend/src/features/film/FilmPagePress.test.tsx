import type { Film } from '@flow-cortex/api-client';
import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { FilmPage } from './FilmPage';
import { film, FILM_PATH } from './filmTestKit';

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
