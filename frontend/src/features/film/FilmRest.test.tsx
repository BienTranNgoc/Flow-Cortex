import type { Film } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import en from '../../locales/en/film.json';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { FilmPage } from './FilmPage';
import { film, FILM_PATH, NONE, scene, shootingWithAFailure } from './filmTestKit';

function open(current: Film) {
  const calls = stubApi({ [`GET ${FILM_PATH}`]: { status: 200, body: current } });
  renderRoute('/films/:id', '/films/f1', <FilmPage />);
  return { calls, user: userEvent.setup() };
}

const failedClip = {
  state: 'FAILED',
  url: NONE,
  failureCode: 'provider_timeout',
  tries: 1,
  behind: false,
} as const;

/** The second scene failed, so the film rests at its storyboard. */
const resting = (over: Partial<Film> = {}) =>
  film({
    failureCode: 'provider_timeout',
    scenes: [
      scene(1, {
        clip: {
          state: 'DONE',
          url: 'https://files.test/scene-1.mp4?sig=1',
          failureCode: NONE,
          tries: 1,
          behind: false,
        },
      }),
      scene(2, { clip: failedClip }),
    ],
    progress: { storyboardDone: 6, storyboardTotal: 6, clipsDone: 1, clipsTotal: 2 },
    offers: [{ action: 'RESUME', credits: 270 }],
    ...over,
  });

const strip = () => screen.getByRole('list', { name: 'Scenes' });
const sceneButton = (n: number) =>
  within(strip()).getByRole('button', { name: new RegExp(`^Scene ${n}`) });
const before = (first: Node, second: Node) =>
  Boolean(first.compareDocumentPosition(second) & Node.DOCUMENT_POSITION_FOLLOWING);

describe('an unknown price, sent as null', () => {
  it.each([
    ['STORYBOARD', /Continue the storyboard/],
    ['SHOOT', /Shoot 12 seconds/],
    ['RESUME', /Continue/],
  ] as const)('cannot be pressed for %s and shows no price', async (action, name) => {
    const { calls, user } = open(film({ offers: [{ action, credits: NONE }] }));

    const button = await screen.findByRole('button', { name });
    expect(button).toHaveAttribute('aria-disabled', 'true');
    expect(button).not.toHaveTextContent(/credits/);
    expect(screen.getByText(/price is not known/)).toBeInTheDocument();
    expect(screen.queryByText('Total, at most')).not.toBeInTheDocument();
    await user.click(button);

    expect(calls.filter((call) => call.method === 'POST')).toEqual([]);
  });
});

describe('a film that rests on a failed scene', () => {
  it('tells why once, above the player', async () => {
    open(resting());

    const reason = await screen.findByText(/Error code: provider_timeout/, {
      selector: '.film-note p',
    });
    expect(before(reason, screen.getByRole('region', { name: 'Film player' }))).toBe(true);
    expect(document.querySelectorAll('.film-note--bad')).toHaveLength(1);
  });

  it.each([
    [
      'provider_timeout',
      'The AI service took too long on this step. Try running again in a few minutes.',
    ],
    ['lease_expired', 'The media engine stopped responding. Try running again.'],
    ['never_heard_of', 'This step stopped with an error.'],
  ])('tells %s in its own or the general sentence, with the code', async (code, sentence) => {
    open(resting({ failureCode: code, scenes: [scene(1), scene(2)] }));

    expect(await screen.findByText(`${sentence} Error code: ${code}.`)).toBeInTheDocument();
  });

  it.each([
    'script_rejected',
    'writer_busy',
    'writer_unavailable',
    'pictures_gone',
    'film_deleted',
  ] as const)('tells %s in its own sentence without a code', async (code) => {
    open(film({ status: 'FAILED', failureCode: code, scenes: [], offers: [] }));

    expect(await screen.findByText(en.failure[code])).toBeInTheDocument();
    expect(screen.queryByText(/Error code/)).not.toBeInTheDocument();
  });

  it('says above the player that it stopped', async () => {
    open(resting({ failureCode: NONE, scenes: [scene(1), scene(2)] }));

    const stopped = await screen.findByText(/Stopped with scenes left to shoot/);
    expect(before(stopped, screen.getByRole('region', { name: 'Film player' }))).toBe(true);
  });

  it('marks the failed scene and opens on it', async () => {
    open(resting());

    await screen.findByRole('list', { name: 'Scenes' });
    expect(sceneButton(2)).toHaveAttribute('aria-pressed', 'true');
    const state = within(sceneButton(2)).getByText('Not shot');
    expect(state).toHaveClass('film-strip__meta--failed');
    expect(state.querySelector('svg')).not.toBeNull();
  });

  it('keeps the scene the member picked', async () => {
    const { user } = open(resting());
    await screen.findByRole('list', { name: 'Scenes' });

    await user.click(sceneButton(1));

    expect(sceneButton(1)).toHaveAttribute('aria-pressed', 'true');
    expect(sceneButton(2)).toHaveAttribute('aria-pressed', 'false');
  });
});

describe('two scenes that failed for the same reason', () => {
  it('each say so', async () => {
    const { user } = open(
      resting({ scenes: [scene(1, { clip: failedClip }), scene(2, { clip: failedClip })] }),
    );
    await screen.findByRole('list', { name: 'Scenes' });
    const reason = () =>
      within(screen.getByRole('tabpanel')).getByText(/Error code: provider_timeout/);

    expect(reason()).toBeInTheDocument();
    await user.click(sceneButton(2));

    expect(reason()).toBeInTheDocument();
  });
});

describe('a failed scene while the film works', () => {
  it('stands with its reason at the scene and nothing says the film stopped', async () => {
    const { user } = open(shootingWithAFailure());
    await screen.findByRole('list', { name: 'Scenes' });

    await user.click(sceneButton(1));

    expect(
      within(screen.getByRole('tabpanel')).getByText(/Error code: provider_timeout/),
    ).toBeInTheDocument();
    expect(document.querySelectorAll('.film-note--bad')).toHaveLength(1);
    expect(screen.queryByText(/Stopped|Everything already made/)).not.toBeInTheDocument();
  });
});

describe('a film that stopped for credits or a price', () => {
  const unpaid = () =>
    resting({
      failureCode: 'insufficient_credits',
      scenes: [
        scene(1),
        scene(2, { clip: { ...failedClip, failureCode: 'insufficient_credits' } }),
      ],
    });

  it('shows the scene without credits as waiting, with no error mark', async () => {
    open(unpaid());

    await screen.findByRole('list', { name: 'Scenes' });
    const state = within(sceneButton(2)).getByText('Waiting to be shot');
    expect(state).not.toHaveClass('film-strip__meta--failed');
    expect(state.querySelector('svg')).toBeNull();
    // Nothing failed, so no scene is picked for the member.
    expect(sceneButton(1)).toHaveAttribute('aria-pressed', 'false');
    expect(sceneButton(2)).toHaveAttribute('aria-pressed', 'false');
    expect(
      screen.getByText('There are not enough credits to go on.', { selector: '.film-note p' }),
    ).toBeInTheDocument();
    expect(screen.queryByText(/Error code/)).not.toBeInTheDocument();
  });

  it('says that the price rose', async () => {
    open(resting({ failureCode: 'price_changed', scenes: [scene(1), scene(2)] }));

    expect(
      await screen.findByText(/The price rose/, { selector: '.film-note p' }),
    ).toBeInTheDocument();
    expect(screen.queryByText(/Error code/)).not.toBeInTheDocument();
  });
});

describe('the poster of a video', () => {
  const done = () =>
    film({
      status: 'DONE',
      offers: [],
      scenes: [1, 2].map((n) =>
        scene(n, {
          clip: {
            state: 'DONE',
            url: `https://files.test/scene-${n}.mp4`,
            failureCode: NONE,
            tries: 1,
            behind: false,
          },
        }),
      ),
      film: { playUrl: 'https://files.test/film.mp4', downloadUrl: NONE, durationMs: NONE },
    });

  it('is the first scene for the film and its own scene for a clip', async () => {
    const { user } = open(done());
    await screen.findByRole('list', { name: 'Scenes' });
    const poster = () => document.querySelector('video')?.getAttribute('poster');

    expect(poster()).toBe('https://files.test/scene-1.png?sig=1');
    await user.click(sceneButton(2));

    expect(poster()).toBe('https://files.test/scene-2.png?sig=1');
    expect(screen.getByLabelText('Clip of scene 2')).toBeInTheDocument();
    await user.click(sceneButton(2));

    expect(screen.getByLabelText('Whole film')).toBeInTheDocument();
    expect(poster()).toBe('https://files.test/scene-1.png?sig=1');
  });
});
