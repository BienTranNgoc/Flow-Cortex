import type { Film } from '@flow-cortex/api-client';
import { formatDateTime } from '@flow-cortex/i18n';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { pollInterval } from './filmModel';
import { FilmPage } from './FilmPage';
import { film, FILM_PATH, finishedFilm, NONE, scene } from './filmTestKit';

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
    const nothing = { scenes: [], characters: [], places: [], offers: [], spentCredits: 0 };
    open(ok(film({ status: 'DRAFTING', ...nothing })));

    expect(await screen.findByText('Writing the script')).toBeInTheDocument();
    expect(screen.queryByRole('tablist')).not.toBeInTheDocument();
    expect(screen.queryByText(/^Spent:/)).not.toBeInTheDocument();
  });

  it.each(['RUNNING', 'PENDING'] as const)(
    'counts what is made in place of the board while a place is %s',
    async (state) => {
      const waiting = { state: 'PENDING', tries: 0, behind: false } as const;
      open(
        ok(
          film({
            status: 'DRAFTING',
            offers: [],
            places: [{ id: 'p1', name: 'Bến Sậy', picture: { ...waiting, state } }],
            scenes: [scene(1), scene(2, { picture: waiting })],
          }),
        ),
      );

      const steps = (await screen.findByText('Writing the script')).closest('ol');
      expect([...(steps?.children ?? [])].map((step) => step.textContent)).toEqual([
        'Writing the scriptDone',
        'Drawing the characters1/1',
        'Drawing the places0/1',
        'Drawing the scenes1/2',
        'Reading the lines2/2',
      ]);
      expect(
        screen.getByText('Nothing is shot yet. You see the storyboard first.'),
      ).toBeInTheDocument();
      expect(screen.queryByRole('tablist')).not.toBeInTheDocument();
      expect(screen.queryByRole('list', { name: 'Scenes' })).not.toBeInTheDocument();
    },
  );

  it('shows the storyboard with scenes, lines, price and the shoot button', async () => {
    open(ok(film()));

    expect(await screen.findByRole('heading', { level: 1 })).toHaveTextContent('Ngọn đèn bến sông');
    expect(screen.getByRole('button', { name: /Shoot 12 seconds/ })).toHaveTextContent('540');
    expect(screen.getByText('Đèn ơi 1')).toHaveAttribute('lang', 'vi');
    expect(
      screen.getByRole('button', { name: 'Listen to the line of Mây, scene 1' }),
    ).not.toHaveAttribute('aria-pressed');
    const tiles = screen.getAllByRole('button', { name: /^Scene \d/ });
    expect(tiles).toHaveLength(2);
    // The ring of the button goes round the picture too.
    expect(tiles[0]?.querySelector('img')).not.toBeNull();
    expect(screen.getByText('Spent: 130 credits')).toBeInTheDocument();
    const panel = within(screen.getByRole('tabpanel'));
    expect(panel.getByText('Mây cầm đèn ra bến 1')).toBeInTheDocument();
    expect(panel.getByText('night')).toBeInTheDocument();
    expect(panel.getByText('Bến Sậy, Mây')).toBeInTheDocument();
  });

  it('reads as a story on the script tab', async () => {
    const { user } = open(ok(film()));

    await user.click(await screen.findByRole('tab', { name: 'Script' }));

    const parts = within(screen.getByRole('tabpanel'))
      .getAllByRole('heading', { level: 3 })
      .map((heading) => heading.closest('section'));
    expect(parts).toHaveLength(2);
    expect(parts[0]).toHaveTextContent(/^Scene 1.*Mây cầm đèn ra bến 1.*Đèn ơi 1/);
    expect(parts[1]).toHaveTextContent(/^Scene 2.*Mây cầm đèn ra bến 2.*Đèn ơi 2/);
  });

  it.each([
    ['Scene', ['Mây', 'Bến Sậy, Mây', 'Mây cầm đèn ra bến 1', 'Đèn ơi 1']],
    [
      'Script',
      [
        'Mây',
        'Bến Sậy, Mây',
        'Mây cầm đèn ra bến 1',
        'Mây cầm đèn ra bến 2',
        'Đèn ơi 1',
        'Đèn ơi 2',
      ],
    ],
    ['Cast and places', ['Mây', 'Bến Sậy']],
  ])('is English but for the words of the film on the tab %s', async (name, words) => {
    const { user } = open(ok(film()));

    await user.click(await screen.findByRole('tab', { name }));

    const marked = new Set(
      [...document.body.querySelectorAll('[lang="vi"]')].map((element) => element.textContent),
    );
    expect(marked).toEqual(new Set(['Ngọn đèn bến sông', 'Mây: Đèn ơi 1', ...words]));
    const page = document.body.cloneNode(true) as HTMLElement;
    page.querySelectorAll('[lang="vi"]').forEach((element) => element.remove());
    // Names stand in English sentences and labels too.
    expect(page.innerHTML.replace(/Mây|Bến Sậy|Trúc Ly/g, '')).not.toMatch(
      /[\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u1EF9]/,
    );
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

  it('plays a made clip while the others are shot', async () => {
    const shooting = film({ status: 'SHOOTING', offers: [], scenes: clips('DONE', 'RUNNING') });
    const { user } = open(ok(shooting));

    await user.click(await screen.findByRole('button', { name: /^Scene 1/ }));

    expect(screen.getByLabelText('Clip of scene 1')).toHaveAttribute(
      'src',
      'https://files.test/scene-1.mp4?sig=1',
    );
  });

  it('says that the film is being put together', async () => {
    open(ok(film({ status: 'FINISHING', offers: [], scenes: clips('DONE', 'DONE') })));

    expect(await screen.findByText('Putting the film together')).toBeInTheDocument();
    expect(screen.getByText('Putting together')).toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: /^(Shoot|Continue|Put|Rebuild|Download)/ }),
    ).not.toBeInTheDocument();
  });

  it('plays a finished film and downloads it with its newest link', async () => {
    const saved: string[][] = [];
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
      this: HTMLAnchorElement,
    ) {
      saved.push([this.href, this.download]);
    });
    let reads = 0;
    const { calls, user } = open(() => {
      reads += 1;
      return ok(
        film({
          status: 'DONE',
          offers: [],
          scenes: clips('DONE', 'DONE'),
          film: {
            playUrl: `https://files.test/film.mp4?sig=${reads}`,
            downloadUrl: `https://files.test/film.mp4?dl=${reads}`,
          },
        }),
      )();
    });

    await user.click(await screen.findByRole('button', { name: 'Download the film' }));

    await waitFor(() => expect(click).toHaveBeenCalled());
    expect(saved).toEqual([['https://files.test/film.mp4?dl=2', 'Ngọn đèn bến sông.mp4']]);
    expect(calls.filter((call) => call.path === FILM_PATH)).toHaveLength(2);
    expect(document.querySelector('video')).toHaveAttribute(
      'src',
      'https://files.test/film.mp4?sig=1',
    );
    click.mockRestore();
  });

  it('plays a finished film without a download address and offers no download', async () => {
    const playUrl = 'https://files.test/film.mp4?sig=1';
    open(ok(finishedFilm({ film: { playUrl, downloadUrl: NONE } })));

    expect(await screen.findByLabelText('Whole film')).toHaveAttribute('src', playUrl);
    expect(screen.queryByRole('button', { name: /^Download/ })).not.toBeInTheDocument();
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
    expect(screen.getByText('Not finished')).toBeInTheDocument();
    expect(screen.queryByRole('tablist')).not.toBeInTheDocument();
    expect(screen.queryByText('Making the storyboard')).not.toBeInTheDocument();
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
    let fails = true;
    const { calls, user } = open(() => (fails ? { status: 500 } : { status: 200, body: film() }));

    const retry = await screen.findByRole('button', { name: 'Try again' });
    expect(calls.filter((call) => call.path === FILM_PATH)).toHaveLength(1);
    fails = false;
    await user.click(retry);

    expect(await screen.findByRole('list', { name: 'Scenes' })).toBeInTheDocument();
    expect(calls.filter((call) => call.path === FILM_PATH)).toHaveLength(2);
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

describe('FilmPage reading by itself', () => {
  beforeEach(() => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  const pass = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
  const reads = (calls: { path: string }[]) =>
    calls.filter((call) => call.path === FILM_PATH).length;

  it.each(['DRAFTING', 'STORYBOARD', 'SHOOTING', 'FINISHING'] as const)(
    'goes on while the film is %s',
    async (status) => {
      const { calls } = open(ok(film({ status, offers: [] })));
      await screen.findByRole('heading', { level: 1 });
      const before = reads(calls);

      await pass(4000);

      await waitFor(() => expect(reads(calls)).toBeGreaterThan(before));
    },
  );

  it('opens the board once the storyboard is made', async () => {
    let current = film({ status: 'DRAFTING', scenes: [], offers: [] });
    open(() => ({ status: 200, body: current }));
    await screen.findByText('Writing the script');

    current = film();
    await pass(4000);

    expect(await screen.findByRole('list', { name: 'Scenes' })).toBeInTheDocument();
    expect(screen.queryByText('Writing the script')).not.toBeInTheDocument();
  });

  it('shows the film once it is done and then stops', async () => {
    let current = film({ status: 'FINISHING', offers: [], scenes: clips('DONE', 'DONE') });
    const { calls } = open(() => ({ status: 200, body: current }));
    await screen.findByText('Putting the film together');

    current = finishedFilm();
    await pass(4000);
    expect(await screen.findByLabelText('Whole film')).toBeInTheDocument();
    const before = reads(calls);
    await pass(20_000);

    expect(reads(calls)).toBe(before);
  });

  it('stops at a film that can no longer be read', async () => {
    let gone = false;
    const { calls } = open(() => (gone ? { status: 404 } : { status: 200, body: film() }));
    await screen.findByRole('list', { name: 'Scenes' });

    gone = true;
    await pass(4000);
    expect(await screen.findByText('There is no such film.')).toBeInTheDocument();
    expect(screen.queryByRole('list', { name: 'Scenes' })).not.toBeInTheDocument();
    const before = reads(calls);
    await pass(20_000);

    expect(reads(calls)).toBe(before);
  });

  it.each([
    ['fails', 500],
    ['is refused', 403],
  ])('does not begin when the first read %s', async (_, status) => {
    const { calls } = open({ status });
    await screen.findByRole('button', { name: 'Try again' });

    await pass(60_000);

    expect(reads(calls)).toBe(1);
  });
});

describe('FilmPage bringing the player into view', () => {
  const shown: [Element, unknown][] = [];

  beforeEach(() => {
    shown.length = 0;
    // jsdom has no layout, so it has no scrollIntoView either.
    Object.assign(Element.prototype, {
      scrollIntoView(this: Element, options: unknown) {
        shown.push([this, options]);
      },
    });
    vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined);
  });
  afterEach(() => {
    Reflect.deleteProperty(Element.prototype, 'scrollIntoView');
    vi.restoreAllMocks();
  });

  it('does so for a picked scene, not for a line that is played or a press on text', async () => {
    const { user } = open(ok(film()));

    await user.click(await screen.findByRole('button', { name: /^Listen to the line of Mây/ }));
    await user.click(screen.getByText('Mây cầm đèn ra bến 1'));
    expect(shown).toEqual([]);

    await user.click(screen.getByRole('button', { name: /^Scene 2/ }));

    expect(shown).toHaveLength(1);
    expect(shown[0]?.[0]).toContainElement(screen.getByRole('region', { name: 'Film player' }));
    // A player in sight stays where it is.
    expect(shown[0]?.[1]).toEqual({ block: 'nearest' });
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

    expect(shoot).toHaveFocus();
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
