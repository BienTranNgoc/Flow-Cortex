import type { Film } from '@flow-cortex/api-client';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { pollInterval } from './filmModel';
import { FilmPage } from './FilmPage';
import { changedFilm, FILM_PATH, NONE, redoableScene, scene } from './filmTestKit';

function open(read: () => Film, answer: Handler = { status: 500 }) {
  const calls = stubApi({
    [`GET ${FILM_PATH}`]: () => ({ status: 200, body: read() }),
    [`POST ${FILM_PATH}/rebuild`]: answer,
  });
  renderRoute('/films/:id', '/films/f1', <FilmPage />);
  const posts = () => calls.filter((call) => call.method === 'POST').map((call) => call.body);
  return { posts, user: userEvent.setup() };
}

const button = () => screen.findByRole('button', { name: /Rebuild the film/ });
const player = () => document.querySelector('video');
const readingAgain = redoableScene(1, {
  lines: scene(1).lines.map((line) => ({
    ...line,
    sound: { ...line.sound, state: 'PENDING', tries: 1 },
  })),
});
const building = changedFilm({ status: 'FINISHING', offers: [] });

describe('a finished film that changed', () => {
  it('offers the rebuild with its price and music, and plays and downloads the old film', async () => {
    open(() => changedFilm({ music: 'own' }));

    const rebuild = await button();
    expect(rebuild).toHaveTextContent('150');
    expect(rebuild).not.toHaveAttribute('aria-disabled', 'true');
    expect(screen.getByRole('button', { name: 'Download the old film' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Download the film' })).toBeNull();
    expect(screen.getByRole('heading', { name: /changes that are not in it/ })).toBeInTheDocument();
    expect(screen.getByText('Background music: your own music')).toBeInTheDocument();
    expect(player()).toHaveAttribute('src', 'https://files.test/film.mp4?sig=1');
  });

  it('says that the rebuilt film will have no music', async () => {
    open(() => changedFilm());

    expect(await screen.findByText(/no background music/)).toBeInTheDocument();
  });

  it('holds the rebuild with its reason while a line is read', async () => {
    const { posts, user } = open(() =>
      changedFilm({ offers: [], scenes: [readingAgain, scene(2)] }),
    );

    const rebuild = await button();
    expect(rebuild).toHaveAttribute('aria-disabled', 'true');
    expect(screen.getByText(/then rebuild/)).toBeInTheDocument();
    await user.click(rebuild);
    expect(posts()).toEqual([]);
  });

  it('is read while a line waits to be read again and not once it rests', () => {
    const waiting = changedFilm({ offers: [], scenes: [readingAgain, scene(2)] });

    expect(pollInterval(waiting)).toBe(4000);
    expect(pollInterval(changedFilm())).toBe(false);
  });

  it('is read until the price of the rebuild is known', () => {
    const unknown = changedFilm({
      offers: [{ action: 'REBUILD', credits: NONE }],
      rebuild: { credits: NONE, after: 4, failureCode: NONE },
    });

    expect(pollInterval(unknown)).toBe(4000);
  });

  it('says that the old film stays while the rebuild waits for its turn', async () => {
    open(() => ({ ...building, waitingForTurn: true }));

    expect(await screen.findByText(/old film stays/)).toBeInTheDocument();
  });

  it('keeps the old film while the new one is put together', async () => {
    open(() => building);

    expect(await screen.findByText('Rebuilding the film')).toBeInTheDocument();
    expect(screen.getByText(/old film stays/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Download the old film' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Rebuild the film/ })).toBeNull();
    expect(player()).toHaveAttribute('src', 'https://files.test/film.mp4?sig=1');
  });

  it.each([
    ['price_changed', /above what you agreed to/],
    ['strange_code', /strange_code/],
  ])('says that a rebuild stopped with %s and that the old film stays', async (code, reason) => {
    open(() => changedFilm({ rebuild: { credits: 100, after: 5, failureCode: code } }));

    expect(await screen.findByText(reason)).toBeInTheDocument();
    expect(screen.getByText(/The last rebuild did not work/)).toBeInTheDocument();
    expect(await button()).toBeInTheDocument();
  });
});

describe('a press on the rebuild', () => {
  it('sends its price and the number of tries the page shows once', async () => {
    let answer: (reply: { status: number; body: Film }) => void = () => {};
    const { posts, user } = open(
      () => changedFilm(),
      () => new Promise((resolve) => (answer = resolve)),
    );
    const pressed = await button();

    await user.click(pressed);
    await user.click(pressed);
    await waitFor(() => expect(posts()).toHaveLength(1));
    answer({ status: 202, body: building });

    expect(await screen.findByText('Rebuilding the film')).toBeInTheDocument();
    expect(posts()).toEqual([{ after: 4, credits: 150 }]);
  });

  it('is not called failed after a lost answer when the film is being rebuilt', async () => {
    let current = changedFilm();
    const { posts, user } = open(
      () => current,
      () => {
        current = building;
        return { status: 502 };
      },
    );

    await user.click(await button());

    expect(await screen.findByText('Rebuilding the film')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).toBeNull();
    expect(posts()).toHaveLength(1);
  });

  it('is not called lost when it was taken and has already failed', async () => {
    let current = changedFilm();
    const { user } = open(
      () => current,
      () => {
        current = changedFilm({ rebuild: { credits: 150, after: 5, failureCode: 'run_timeout' } });
        return { status: 502 };
      },
    );

    await user.click(await button());

    // On the page and in what is read out.
    expect(await screen.findAllByText(/The last rebuild did not work/)).toHaveLength(2);
    expect(screen.queryByRole('alert')).toBeNull();
  });
});
