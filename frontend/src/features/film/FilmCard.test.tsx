import type { Film, FilmScene } from '@flow-cortex/api-client';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { shootBegan } from './filmModel';
import { FilmPage } from './FilmPage';
import { FilmPlayer } from './FilmPlayer';
import {
  castFilm,
  failedAlone,
  film,
  FILM_PATH,
  finishedFilm,
  NONE,
  redoableScene,
  scene,
  shotScene,
} from './filmTestKit';

const NO_CLIP = {
  state: 'DONE',
  url: NONE,
  failureCode: NONE,
  retryCredits: NONE,
  tries: 0,
  behind: false,
} as const;

/** The third scene, a card, as the server sends it. */
const card = (over: Partial<FilmScene> = {}) =>
  scene(3, {
    characterIds: [],
    lines: [],
    clip: NO_CLIP,
    cardText: 'Nửa đêm, nước sông dâng.',
    ...over,
  });
const picture = (over: Partial<FilmScene['picture']>) => ({ ...scene(3).picture, ...over });

function open(shown: Film) {
  const calls = stubApi({ [`GET ${FILM_PATH}`]: () => ({ status: 200, body: shown }) });
  renderRoute('/films/:id', '/films/f1', <FilmPage />);
  return { calls, user: userEvent.setup() };
}

const inStrip = async () =>
  within(await screen.findByRole('list', { name: 'Scenes' })).getByRole('button', {
    name: /^Scene 3/,
  });

describe('a card of a film', () => {
  it('is named in the strip, with its drawing before that', async () => {
    open(film({ scenes: [scene(1), scene(2), card()] }));

    expect(await inStrip()).toHaveTextContent('Text scene');
    expect(await inStrip()).not.toHaveTextContent('Shot');
  });

  it.each([
    ['RUNNING', 'Drawing'],
    ['FAILED', 'Not drawn'],
  ] as const)('says in the strip that its picture is %s', async (state, text) => {
    open(film({ scenes: [scene(1), scene(2), card({ picture: picture({ state, url: NONE }) })] }));

    expect(await inStrip()).toHaveTextContent(text);
    expect(await inStrip()).not.toHaveTextContent('Text scene');
  });

  it('does not make a storyboard a film whose shoot began', () => {
    const board = film({ scenes: [scene(1), scene(2), card()] });

    expect(shootBegan(board)).toBe(false);
    expect(shootBegan({ ...board, scenes: [scene(1, { clip: failedAlone }), card()] })).toBe(true);
  });

  it('has its words and a new picture as the only thing to press', async () => {
    const made = redoableScene(3);
    const { user } = open(
      film({ scenes: [redoableScene(1), redoableScene(2), card({ picture: made.picture })] }),
    );
    await user.click(await inStrip());

    expect(screen.getByRole('heading', { name: 'Scene 3: text scene' })).toBeInTheDocument();
    const panel = screen.getByRole('tabpanel');
    expect(within(panel).getByText(/Nửa đêm, nước sông dâng\./)).toBeInTheDocument();
    expect(within(panel).getByText(/no clip to pay for/)).toBeInTheDocument();
    expect(within(panel).getAllByRole('button')).toHaveLength(1);
    expect(
      within(panel).getByRole('button', { name: /^Draw the picture again scene 3/ }),
    ).toHaveTextContent('12');
  });

  it('offers nothing in a finished film', async () => {
    const { user } = open(finishedFilm({ scenes: [shotScene(1), shotScene(2), card()] }));
    await user.click(await inStrip());

    expect(screen.getByRole('heading', { name: 'Scene 3: text scene' })).toBeInTheDocument();
    expect(within(screen.getByRole('tabpanel')).queryAllByRole('button')).toEqual([]);
    expect(within(screen.getByRole('tabpanel')).queryAllByRole('textbox')).toEqual([]);
  });

  it('has a way back to the whole film', async () => {
    const { user } = open(finishedFilm({ scenes: [shotScene(1), shotScene(2), card()] }));
    await user.click(await inStrip());
    expect(screen.queryByLabelText('Whole film')).toBeNull();

    await user.click(screen.getByRole('button', { name: 'Watch the whole film' }));

    expect(screen.getByLabelText('Whole film')).toBeInTheDocument();
  });

  it('says that a picture drawn after the shoot began is used when the film is joined', async () => {
    const made = redoableScene(3);
    const { user } = open(
      film({
        scenes: [scene(1, { clip: failedAlone }), scene(2), card({ picture: made.picture })],
      }),
    );
    await user.click(await inStrip());

    expect(screen.getByText(/used when the film is put together/)).toBeInTheDocument();
    expect(screen.queryByText(/used when this scene is shot/)).toBeNull();
  });

  it('is left out of a look that is tried after the shoot', async () => {
    const places = castFilm().places.map((place) => ({ ...place, lookCredits: 120 }));
    const { user } = open(
      finishedFilm({
        characters: [],
        places: [...places, { ...places[0]!, id: 'p2', name: 'Con đê', lookCredits: NONE }],
        scenes: [
          shotScene(1),
          shotScene(2),
          card(),
          card({ id: 's4', position: 4, placeId: 'p2' }),
        ],
      }),
    );
    await user.click(await screen.findByRole('tab', { name: 'Cast and places' }));

    expect(
      screen.getByRole('button', { name: /^Try it in scenes: 2 of Bến Sậy/, hidden: true }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Try it.* of Con đê/, hidden: true })).toBeNull();
  });
});

describe('a card in the storyboard player', () => {
  const show = (scenes: FilmScene[]) =>
    render(
      <FilmPlayer film={film({ scenes })} picked={null} onWhole={() => {}} onExpired={() => {}} />,
    );

  it('shows its words over its picture and says them to a screen reader', () => {
    show([card()]);

    expect(screen.getByText('Nửa đêm, nước sông dâng.')).toHaveAttribute('lang', 'vi');
    expect(
      screen.getByRole('img', { name: 'Storyboard, scene 3, text: “Nửa đêm, nước sông dâng.”' }),
    ).toBeInTheDocument();
  });

  it('leaves a scene without a card as it was', () => {
    const { container } = show([scene(1, { cardText: NONE })]);

    expect(screen.getByRole('img', { name: 'Storyboard, scene 1' })).toBeInTheDocument();
    expect(container.querySelector('.film-card-text')).toBeNull();
  });
});
