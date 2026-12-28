import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { FilmPage } from './FilmPage';
import { film, FILM_ID, FILM_PATH } from './filmTestKit';

const BALANCE = '/api/v1/credits/balance';

function open() {
  const calls = stubApi({
    [`GET ${FILM_PATH}`]: { status: 200, body: film() },
    'GET /api/v1/features': { status: 200, body: { filmStudio: true, credits: true } },
    [`GET ${BALANCE}`]: { status: 200, body: { balance: 1000 } },
  });
  const { queryClient } = renderRoute('/films/:id', '/films/f1', <FilmPage />);
  const change = (over: Parameters<typeof film>[0]) =>
    act(() => {
      queryClient.setQueryData(['films', FILM_ID], film(over));
    });
  return { calls, change, user: userEvent.setup() };
}

const sceneOne = () => screen.findByRole('button', { name: /^Scene 1/ });

describe('a film page that stays open', () => {
  it('reads the balance again when the film has spent more', async () => {
    const { calls, change } = open();
    const reads = () => calls.filter((call) => call.path === BALANCE).length;
    await screen.findByText('Balance: 1,000 credits');
    const before = reads();

    change({ spentCredits: 200 });

    await waitFor(() => expect(reads()).toBeGreaterThan(before));
  });

  it('leaves the focus alone after a click on empty space', async () => {
    const { change, user } = open();
    await user.click(await sceneOne());
    await user.click(document.body);

    change({ spentCredits: 200 });

    expect(document.body).toHaveFocus();
  });

  it('moves the focus to the title when the focused button has left the page', async () => {
    const { change } = open();
    const shoot = await screen.findByRole('button', { name: /Shoot 12 seconds/ });
    act(() => shoot.focus());

    change({ status: 'SHOOTING', offers: [] });

    await waitFor(() => expect(screen.getByRole('heading', { level: 1 })).toHaveFocus());
  });
});
