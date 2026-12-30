import type { Film } from '@flow-cortex/api-client';
import { formatDateTime } from '@flow-cortex/i18n';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { pollInterval } from './filmModel';
import { FilmPage } from './FilmPage';
import { film, FILM_PATH, finishedFilm, scene } from './filmTestKit';

const ok = (body: Film) => () => ({ status: 200, body });

function open(read: Handler) {
  const calls = stubApi({ [`GET ${FILM_PATH}`]: read });
  renderRoute('/films/:id', '/films/f1', <FilmPage />);
  return { calls, user: userEvent.setup() };
}

const clips = (first: 'DONE' | 'RUNNING', second: 'DONE' | 'RUNNING') => [
  scene(1, {
    clip: { state: first, url: 'https://files.test/scene-1.mp4?sig=1', tries: 1, behind: false },
  }),
  scene(2, { clip: { state: second, tries: 1, behind: false } }),
];

describe('FilmPage', () => {
  it.each([
    ['16:9', false],
    ['9:16', true],
  ])('shapes the page of a %s film by its frame', async (frame, upright) => {
    open(ok(film({ frame })));

    const heading = await screen.findByRole('heading', { level: 1 });

    expect(heading.closest('.film-page')?.classList.contains('film-page--upright')).toBe(upright);
  });

  it('shows only the progress while the storyboard is being made', async () => {
    open(ok(film({ status: 'DRAFTING', scenes: [], characters: [], places: [], offers: [] })));

    expect(await screen.findByText('Writing the script')).toBeInTheDocument();
    expect(screen.queryByRole('tablist')).not.toBeInTheDocument();
  });

  it('shows the storyboard with scenes, lines, price and the shoot button', async () => {
    open(ok(film()));

    expect(await screen.findByRole('heading', { level: 1 })).toHaveTextContent('Ngọn đèn bến sông');
    expect(screen.getByRole('button', { name: /Shoot 12 seconds/ })).toHaveTextContent('540');
    expect(screen.getByText('Đèn ơi 1')).toHaveAttribute('lang', 'vi');
    expect(
      screen.getByRole('button', { name: 'Listen to the line of Mây, scene 1' }),
    ).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: /^Scene \d/ })).toHaveLength(2);
  });

  it('does not let the shoot be pressed without a price', async () => {
    const { calls, user } = open(ok(film({ offers: [{ action: 'SHOOT' }] })));

    const shoot = await screen.findByRole('button', { name: /Shoot 12 seconds/ });
    expect(shoot).toHaveAttribute('aria-disabled', 'true');
    expect(screen.getByText(/price is not known/)).toBeInTheDocument();
    await user.click(shoot);

    expect(calls.filter((call) => call.method === 'POST')).toEqual([]);
  });

  it('shows how far the shoot is', async () => {
    open(
      ok(
        film({
          status: 'SHOOTING',
          offers: [],
          scenes: clips('DONE', 'RUNNING'),
          progress: { storyboardDone: 6, storyboardTotal: 6, clipsDone: 1, clipsTotal: 2 },
        }),
      ),
    );

    expect(await screen.findByRole('progressbar')).toHaveAttribute('aria-valuenow', '1');
    expect(screen.getByText('Shot 1 of 2 scenes')).toBeInTheDocument();
  });

  it('says that the film is being put together', async () => {
    open(ok(film({ status: 'FINISHING', offers: [], scenes: clips('DONE', 'DONE') })));

    expect(await screen.findByText('Putting the film together')).toBeInTheDocument();
  });

  it('plays a finished film and downloads it with its newest link', async () => {
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
    const { calls, user } = open(
      ok(
        film({
          status: 'DONE',
          offers: [],
          scenes: clips('DONE', 'DONE'),
          film: {
            playUrl: 'https://files.test/film.mp4?sig=1',
            downloadUrl: 'https://files.test/film.mp4?dl=1',
          },
        }),
      ),
    );

    await user.click(await screen.findByRole('button', { name: 'Download the film' }));

    await waitFor(() => expect(click).toHaveBeenCalled());
    expect(calls.filter((call) => call.path === FILM_PATH)).toHaveLength(2);
    expect(document.querySelector('video')).toHaveAttribute(
      'src',
      'https://files.test/film.mp4?sig=1',
    );
    click.mockRestore();
  });

  it('offers a resume with the reason when the script failed', async () => {
    open(
      ok(
        film({
          status: 'FAILED',
          failureCode: 'story_refused',
          scenes: [],
          characters: [],
          places: [],
          offers: [{ action: 'RESUME', credits: 0 }],
        }),
      ),
    );

    expect(await screen.findByText(/writer refused this story/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Write the script again' })).toBeInTheDocument();
    expect(screen.queryByRole('tablist')).not.toBeInTheDocument();
  });

  it('says so when there is no such film and offers a new one', async () => {
    open({ status: 404, body: { status: 404, code: 'FILM_NOT_FOUND' } });

    expect(await screen.findByText('There is no such film.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Start a new film' })).toHaveAttribute(
      'href',
      '/films',
    );
  });

  it('offers a retry when the first read fails', async () => {
    const { calls } = open({ status: 500 });

    expect(await screen.findByRole('button', { name: 'Try again' })).toBeInTheDocument();
    expect(calls.filter((call) => call.path === FILM_PATH)).toHaveLength(1);
  });

  it.each([
    ['DRAFTING', 4000],
    ['STORYBOARD', 4000],
    ['SHOOTING', 4000],
    ['FINISHING', 4000],
    ['DONE', false],
    ['FAILED', false],
  ] as const)('reads a %s film every %j ms', (status, expected) => {
    expect(pollInterval(film({ status }))).toBe(expected);
  });

  it('keeps reading a finished film while something is still made', () => {
    expect(pollInterval(film({ status: 'DONE', scenes: clips('DONE', 'RUNNING') }))).toBe(4000);
  });

  it('shows the last sign of life of a clip, or that it waits for a machine', async () => {
    const heardAt = new Date(Date.now() - 3 * 60_000).toISOString();
    open(
      ok(
        film({
          status: 'SHOOTING',
          offers: [],
          scenes: [
            scene(1, { clip: { state: 'RUNNING', heardAt, tries: 1, behind: false } }),
            scene(2, { clip: { state: 'RUNNING', tries: 1, behind: false } }),
          ],
        }),
      ),
    );

    expect(await screen.findByRole('button', { name: /^Scene 1/ })).toHaveTextContent(
      'Last signal: 3 minutes ago',
    );
    expect(screen.getByRole('button', { name: /^Scene 2/ })).toHaveTextContent(
      'Waiting for a machine',
    );
  });

  it('says since when a clip that was given up had been silent', async () => {
    const heardAt = '2026-12-28T07:30:00Z';
    open(
      ok(
        film({
          failureCode: 'lease_expired',
          scenes: [
            scene(1, {
              clip: {
                state: 'FAILED',
                failureCode: 'lease_expired',
                heardAt,
                tries: 1,
                behind: false,
              },
            }),
            scene(2),
          ],
        }),
      ),
    );
    const since = formatDateTime(heardAt, 'en', { dateStyle: 'short', timeStyle: 'short' });

    // The page's text is matched with its spaces normalised, as the time may hold a narrow one.
    const line = `The signal was lost, stopped at ${since}.`.replace(/\s+/g, ' ');
    expect(await screen.findByText(line)).toBeInTheDocument();
  });

  it.each([
    ['SHOOTING', clips('DONE', 'DONE')],
    ['DRAFTING', []],
  ] as const)('says that a %s film waits for its turn', async (status, scenes) => {
    open(ok(film({ status, scenes: [...scenes], offers: [], waitingForTurn: true })));

    expect(await screen.findByText(/waiting for its turn/)).toBeInTheDocument();
  });
});

describe('FilmPage while something of the storyboard is made again', () => {
  const redrawing = film({
    offers: [],
    scenes: [
      scene(1, {
        picture: { state: 'RUNNING', url: 'https://files.test/s1.png', tries: 2, behind: false },
      }),
      scene(2),
    ],
  });

  it('keeps the board, and the shoot button waits, says why and sends nothing', async () => {
    const { calls, user } = open(ok(redrawing));

    const shoot = await screen.findByRole('button', { name: /Shoot 12 seconds/ });
    expect(shoot).toHaveAttribute('aria-disabled', 'true');
    expect(shoot).toHaveAccessibleDescription(/Wait until everything being made is finished/);
    expect(screen.getByRole('tablist')).toBeInTheDocument();
    expect(screen.getByText('Total, at most')).toBeInTheDocument();
    await user.click(shoot);

    expect(calls.filter((call) => call.method === 'POST')).toEqual([]);
  });

  it.each([
    ['FASTER', /will be read a little faster/],
    ['CUT_WORDS', /take out some words/],
  ] as const)('says that the lines of a %s scene overrun it', async (lineFit, sentence) => {
    open(ok(film({ scenes: [scene(1, { lineFit })] })));

    expect(await screen.findByText(sentence)).toBeInTheDocument();
  });

  it('does not say that an item is made while the film waits for the member', async () => {
    const waiting = { state: 'PENDING', tries: 1, behind: false } as const;
    const stopped = film({
      offers: [{ action: 'RESUME', credits: 40 }],
      scenes: [scene(1, { picture: waiting })],
    });
    open(ok(stopped));

    expect(await screen.findByRole('heading', { name: 'Scene 1' })).toBeInTheDocument();
    expect(screen.queryByText(/This picture is being drawn/)).toBeNull();
  });

  it.each([
    ['provider_timeout', /Error code: provider_timeout/],
    ['price_changed', /The price rose above what you agreed to, so it was not made again/],
    ['picture_unfit', /The new picture cannot be used for the shoot\./],
    ['image_refused', /The AI service refused this content\./],
  ])('says at the item that a redo failed with %s', async (failureCode, reason) => {
    const url = 'https://files.test/s1.png';
    const picture = { state: 'DONE', url, tries: 2, behind: false } as const;
    open(ok(film({ scenes: [scene(1, { picture: { ...picture, failureCode } })] })));

    const note = await screen.findByText(/the earlier one is still used/);
    expect(note).toHaveTextContent(reason);
  });

  it.each(['Scene', 'Script', 'Cast and places', 'Assistant'])(
    'leaves out no level between the headings of a finished film on the tab %s',
    async (name) => {
      const { user } = open(ok(finishedFilm()));

      await user.click(await screen.findByRole('tab', { name }));

      const levels = screen.getAllByRole('heading').map(({ tagName }) => Number(tagName[1]));
      expect(levels.length).toBeGreaterThan(1);
      expect(levels.filter((level, i) => level > (levels[i - 1] ?? 0) + 1)).toEqual([]);
    },
  );
});
