import type { Film } from '@flow-cortex/api-client';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { FilmPage } from './FilmPage';
import { film, FILM_PATH } from './filmTestKit';

const SHOOT = `POST ${FILM_PATH}/shoot`;
const SHOOTING = film({ status: 'SHOOTING', offers: [] });

function open(read: () => Film, shoot: Handler) {
  const calls = stubApi({
    [`GET ${FILM_PATH}`]: () => ({ status: 200, body: read() }),
    [SHOOT]: shoot,
  });
  renderRoute('/films/:id', '/films/f1', <FilmPage />);
  return { calls, user: userEvent.setup() };
}

const button = () => screen.findByRole('button', { name: /Shoot 12 seconds/ });
const gone = () =>
  waitFor(() => expect(screen.queryByRole('button', { name: /Shoot 12 seconds/ })).toBeNull());
const posts = (calls: { method: string; body: unknown }[]) =>
  calls.filter((call) => call.method === 'POST').map((call) => call.body);

describe('FilmPage presses', () => {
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
