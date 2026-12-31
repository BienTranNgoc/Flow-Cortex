import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { FilmPage } from './FilmPage';
import { film, FILM_ID, FILM_PATH, finishedFilm, NONE, scene } from './filmTestKit';

const BALANCE = '/api/v1/credits/balance';

function open(over: Parameters<typeof film>[0] = {}) {
  const calls = stubApi({
    [`GET ${FILM_PATH}`]: { status: 200, body: film(over) },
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

  it('goes from a picked scene to the whole film once the film is done', async () => {
    const { change, user } = open();
    await user.click(await sceneOne());
    expect(await sceneOne()).toHaveAttribute('aria-pressed', 'true');

    change(finishedFilm());

    expect(await screen.findByLabelText('Whole film')).toBeInTheDocument();
    expect(await sceneOne()).toHaveAttribute('aria-pressed', 'false');
  });

  it('shows the summary of the newest read', async () => {
    const { change } = open();
    await screen.findByText('Mây cầm đèn ra bến 1');

    change({ scenes: [scene(1, { summary: 'Mây quay về nhà' }), scene(2)] });

    expect(await screen.findByText('Mây quay về nhà')).toBeInTheDocument();
    expect(screen.queryByText('Mây cầm đèn ra bến 1')).not.toBeInTheDocument();
  });

  /** Everything a screen reader is told by itself. */
  const told = () =>
    screen
      .getAllByRole('status')
      .map((region) => region.textContent)
      .filter(Boolean);

  it('announces a new status once, but neither the one found nor a single clip', async () => {
    const { change } = open();
    await sceneOne();
    expect(told()).toEqual([]);

    change({ status: 'SHOOTING', offers: [] });
    await waitFor(() => expect(told()).toEqual(['Shooting']));

    const clip = { state: 'DONE', url: NONE, failureCode: NONE, tries: 1, behind: false } as const;
    change({
      status: 'SHOOTING',
      offers: [],
      scenes: [scene(1, { clip }), scene(2)],
      progress: { storyboardDone: 6, storyboardTotal: 6, clipsDone: 1, clipsTotal: 2 },
    });
    expect(await screen.findByText('Shot 1 of 2 scenes')).toBeInTheDocument();
    expect(told()).toEqual(['Shooting']);
  });

  it('announces each new failure once, but not the one found on opening', async () => {
    const { change } = open({ failureCode: 'price_changed' });
    expect(await screen.findByText(/^The price rose above/)).toBeInTheDocument();
    expect(told()).toEqual([]);

    const refused = ['Waiting for you. The AI service refused this content.'];
    change({ failureCode: 'image_refused' });
    await waitFor(() => expect(told()).toEqual(refused));
    change({ failureCode: 'image_refused', spentCredits: 200 });
    expect(await screen.findByText('Spent: 200 credits')).toBeInTheDocument();
    expect(told()).toEqual(refused);

    change({ failureCode: 'insufficient_credits' });
    await waitFor(() =>
      expect(told()).toEqual(['Waiting for you. There are not enough credits to go on.']),
    );
  });
});
