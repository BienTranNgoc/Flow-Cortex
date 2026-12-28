import type { Film, FilmScene } from '@flow-cortex/api-client';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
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

describe('the words of a card', () => {
  const CARD = `PUT ${FILM_PATH}/scenes/s3/card`;
  const LABEL = 'Change the text on the picture of scene 3';
  const board = (over: Partial<FilmScene> = {}) =>
    film({ scenes: [scene(1), scene(2), card({ cardTextOpen: true, ...over })] });

  /** Opens scene 3 of the film that `read` gives at each read. */
  async function openCard(read: () => Film, answer: Handler = { status: 500 }) {
    const calls = stubApi({
      [`GET ${FILM_PATH}`]: () => ({ status: 200, body: read() }),
      [CARD]: answer,
    });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);
    const user = userEvent.setup();
    await user.click(await inStrip());
    const sent = () => calls.filter((call) => call.method === 'PUT').map((call) => call.body);
    return { sent, user, field: () => screen.getByRole('textbox', { name: LABEL }) };
  }
  const save = () => screen.getByRole('button', { name: /^Save the text scene 3/ });

  it('are in a field with their count beside a button that says it is free', async () => {
    const { user, field } = await openCard(() => board());

    expect(field()).toHaveValue('Nửa đêm, nước sông dâng.');
    expect(field()).toHaveAttribute('lang', 'vi');
    expect(field()).toHaveAccessibleDescription(/^24\/60 characters · One short line\./);
    expect(save()).toHaveTextContent('Free');

    await user.clear(field());
    await user.paste('ế'.repeat(60).normalize('NFD'));
    expect(field()).toHaveAccessibleDescription(/^60\/60 characters/);
  });

  it('are shown by the player and the panel as the server answers them', async () => {
    const { sent, user, field } = await openCard(() => board(), {
      status: 200,
      body: board({ cardText: 'Sáng hôm sau' }),
    });

    await user.clear(field());
    await user.type(field(), 'Sáng  hôm sau ☀');
    await user.click(save());

    expect(
      await screen.findByRole('img', { name: 'Storyboard, scene 3, text: “Sáng hôm sau”' }),
    ).toBeInTheDocument();
    expect(await screen.findByText('The text of scene 3 is saved.')).toBeInTheDocument();
    await waitFor(() => expect(field()).toHaveValue('Sáng hôm sau'));
    expect(save()).toHaveFocus();
    expect(sent()).toEqual([{ text: 'Sáng  hôm sau ☀' }]);
  });

  it('are saved with the Enter key, once while the first press is on its way', async () => {
    let reply: (value: { status: number; body: Film }) => void = () => {};
    const { sent, user, field } = await openCard(
      () => board(),
      () => new Promise((resolve) => (reply = resolve)),
    );

    await user.clear(field());
    await user.type(field(), 'Sáng hôm sau{Enter}');
    await waitFor(() => expect(sent()).toEqual([{ text: 'Sáng hôm sau' }]));
    expect(save()).toHaveAttribute('aria-busy', 'true');
    await user.type(field(), '{Enter}');
    await user.click(save());
    reply({ status: 200, body: board({ cardText: 'Sáng hôm sau' }) });

    expect(await screen.findByText('The text of scene 3 is saved.')).toBeInTheDocument();
    expect(sent()).toHaveLength(1);
  });

  it('stay in the field when they are refused and while another scene is shown', async () => {
    const { user, field } = await openCard(() => board(), {
      status: 422,
      body: { status: 422, code: 'FILM_CARD_TEXT', detail: 'The text is too long.' },
    });

    await user.clear(field());
    await user.type(field(), 'Ba năm sau');
    await user.click(save());
    expect(await screen.findByRole('alert')).toHaveTextContent('The text is too long.');
    expect(field()).toHaveValue('Ba năm sau');

    await user.click(screen.getByRole('button', { name: /^Scene 1/ }));
    expect(screen.queryByRole('textbox', { name: LABEL })).toBeNull();
    await user.click(await inStrip());
    expect(field()).toHaveValue('Ba năm sau');
  });

  it('are only read once the shoot began, also when it began in another tab', async () => {
    let current = board();
    const { user, field } = await openCard(
      () => current,
      () => {
        const shooting = card({ cardTextOpen: false });
        current = film({ status: 'SHOOTING', offers: [], scenes: [scene(1), scene(2), shooting] });
        return { status: 409, body: { status: 409, detail: 'This is not possible now.' } };
      },
    );

    await user.type(field(), ' Rồi sáng.');
    await user.click(save());

    await waitFor(() => expect(screen.queryByRole('textbox', { name: LABEL })).toBeNull());
    expect(screen.getByRole('alert')).toHaveTextContent('This is not possible now.');
    expect(screen.queryByRole('button', { name: /^Save the text/ })).toBeNull();
    const panel = within(screen.getByRole('tabpanel'));
    expect(panel.getByText('“Nửa đêm, nước sông dâng.”')).toBeInTheDocument();
  });

  it('are not called unsaved after a lost answer when they were saved', async () => {
    let current = board();
    const { user, field } = await openCard(
      () => current,
      () => {
        current = board({ cardText: 'Sáng hôm sau' });
        return { status: 502 };
      },
    );

    await user.clear(field());
    await user.type(field(), ' Sáng hôm sau');
    await user.click(save());

    expect(await screen.findByText('The text of scene 3 is saved.')).toBeInTheDocument();
    await waitFor(() => expect(field()).toHaveValue('Sáng hôm sau'));
    expect(screen.queryByRole('alert')).toBeNull();
  });
});

describe('words of a card that are not saved', () => {
  const CARD = `PUT ${FILM_PATH}/scenes/s3/card`;
  const LABEL = 'Change the text on the picture of scene 3';
  const board = (cardText = 'Nửa đêm, nước sông dâng.') =>
    film({ scenes: [scene(1), scene(2), card({ cardTextOpen: true, cardText })] });

  async function openCard(read: () => Film, answer: Handler = { status: 500 }) {
    const calls = stubApi({
      [`GET ${FILM_PATH}`]: () => ({ status: 200, body: read() }),
      [CARD]: answer,
    });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);
    const user = userEvent.setup();
    await user.click(await inStrip());
    return { calls, user, field: () => screen.getByRole('textbox', { name: LABEL }) };
  }
  const save = () => screen.getByRole('button', { name: /^Save the text scene 3/ });
  const shoot = () => screen.getByRole('button', { name: /Shoot 12 seconds/ });
  const keepOld = () => screen.getByRole('button', { name: /^Keep the old text/ });

  it('hold the shoot, which closes them for good, until they are taken back', async () => {
    const { calls, user, field } = await openCard(() => board());
    expect(shoot()).toHaveAttribute('aria-disabled', 'false');

    await user.clear(field());
    await user.type(field(), 'Sáng hôm sau');
    await user.click(screen.getByRole('button', { name: /^Scene 1/ }));
    expect(shoot()).toHaveAttribute('aria-disabled', 'true');
    expect(shoot()).toHaveAccessibleDescription(/^The new text of scene 3 is not saved\./);
    await user.click(shoot());
    expect(calls.filter((call) => call.method !== 'GET')).toEqual([]);

    await user.click(await inStrip());
    await user.click(keepOld());
    expect(field()).toHaveValue('Nửa đêm, nước sông dâng.');
    expect(field()).toHaveFocus();
    expect(shoot()).toHaveAttribute('aria-disabled', 'false');
    expect(screen.queryByRole('button', { name: /^Keep the old text/ })).toBeNull();
  });

  it('do not hold the shoot when only the spaces differ', async () => {
    const { user, field } = await openCard(() => board());

    await user.type(field(), '  ');

    expect(shoot()).toHaveAttribute('aria-disabled', 'false');
  });

  it('stay when they were typed while others were on their way', async () => {
    let current = board();
    let reply: () => void = () => {};
    const { user, field } = await openCard(
      () => current,
      () =>
        new Promise((resolve) => {
          reply = () => {
            current = board('Sáng');
            resolve({ status: 200, body: current });
          };
        }),
    );

    await user.clear(field());
    await user.type(field(), 'Sáng{Enter}');
    await waitFor(() => expect(save()).toHaveAttribute('aria-busy', 'true'));
    await user.type(field(), ' hôm sau');
    reply();

    expect(await screen.findByText('The text of scene 3 is saved.')).toBeInTheDocument();
    expect(field()).toHaveValue('Sáng hôm sau');
    expect(shoot()).toHaveAttribute('aria-disabled', 'true');
  });

  it('are named after a lost answer when the film has other ones', async () => {
    let current = board();
    const { user, field } = await openCard(
      () => current,
      () => {
        current = board('Sáng');
        return { status: 502 };
      },
    );

    await user.clear(field());
    await user.type(field(), 'Sáng ☀');
    await user.click(save());

    expect(await screen.findByRole('alert')).toHaveTextContent(/^It is not known whether/);
    expect(field()).toHaveValue('Sáng ☀');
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
