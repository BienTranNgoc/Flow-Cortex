import type { Film, FilmScene } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { pollInterval } from './filmModel';
import { FilmPage } from './FilmPage';
import { film, FILM_ID, FILM_PATH, finishedFilm, NONE, shotScene, triedScene } from './filmTestKit';

const TRY = `POST ${FILM_PATH}/scenes/s1/change`;
const RESHOOT = `POST ${FILM_PATH}/scenes/reshoot`;
const LOOKS = `POST ${FILM_PATH}/looks`;

const withFirst = (first: FilmScene, over: Partial<Film> = {}) =>
  finishedFilm({ scenes: [first, shotScene(2)], ...over });
/** The first press on its way, before any preview is there. */
const drawing = triedScene({ state: 'PENDING', url: NONE, tries: 1 }, NONE);

function open(read: () => Film, routes: Record<string, Handler> = {}) {
  const calls = stubApi({
    [`GET ${FILM_PATH}`]: () => ({ status: 200, body: read() }),
    ...routes,
  });
  const { queryClient } = renderRoute('/films/:id', '/films/f1', <FilmPage />);
  /** What a later read brings. */
  const show = (next: Film) =>
    act(() => {
      queryClient.setQueryData(['films', FILM_ID], next);
    });
  const sent = () => calls.filter((call) => call.method !== 'GET').map((call) => call.body);
  return { sent, show, user: userEvent.setup() };
}

const field = () => screen.findByRole('textbox', { name: 'Change to try in scene 1' });
const draw = () => screen.findByRole('button', { name: /^(Try|Drawing the preview).* scene 1/ });
const shoot = () => screen.findByRole('button', { name: /from the new picture scene 1/ });
const strip = () =>
  within(screen.getByRole('list', { name: 'Scenes' })).getByRole('button', { name: /^Scene 1/ });

describe('a change tried on a shot scene', () => {
  it('is offered only in a finished film and waits for words', async () => {
    const { sent, user } = open(() => finishedFilm());

    expect(await screen.findByText('Write the change you want to try.')).toBeInTheDocument();
    expect(await field()).toHaveAttribute('maxlength', '300');
    expect(await draw()).toHaveTextContent('40');
    await user.click(await draw());

    expect(sent()).toEqual([]);
    expect(screen.queryByRole('button', { name: /from the new picture/ })).toBeNull();
  });

  it('is not shown on a storyboard', async () => {
    open(() => film());

    expect(await screen.findByRole('heading', { name: 'Scene 1' })).toBeInTheDocument();
    expect(screen.queryByText('Try a change')).toBeNull();
  });

  it('is sent once with the keyboard, keeps the focus and holds the shoot until it is drawn', async () => {
    let answer: (reply: { status: number; body: Film }) => void = () => {};
    const { sent, show, user } = open(() => finishedFilm(), {
      [TRY]: () => new Promise((resolve) => (answer = resolve)),
    });
    await user.type(await field(), 'Đèn đỏ');
    const button = await draw();
    act(() => button.focus());

    await user.keyboard('{Enter}{Enter}');
    await waitFor(() => expect(sent()).toHaveLength(1));
    answer({ status: 202, body: withFirst(drawing) });

    expect(await screen.findByText('The preview of this scene is being drawn.')).toBeVisible();
    expect(sent()).toEqual([{ change: 'Đèn đỏ', after: 1, credits: 40 }]);
    expect(button).toHaveFocus();
    expect(button).toHaveAttribute('aria-disabled', 'true');
    expect(strip()).toHaveTextContent('Drawing a preview');
    expect(screen.getByRole('button', { name: /one more time scene 1/ })).toHaveAttribute(
      'aria-disabled',
      'true',
    );
    expect(screen.getByText(/You can shoot again once it is drawn/)).toBeInTheDocument();

    show(withFirst(triedScene()));

    expect(await screen.findByText('The preview of scene 1 is ready.')).toBeInTheDocument();
    expect(strip()).toHaveTextContent('Has a preview');
    expect(await field()).toHaveValue('Đèn đỏ');
  });

  it('shows the picture in use beside the preview', async () => {
    open(() => withFirst(triedScene()));

    const inUse = (await screen.findAllByText('In use')).find((it) => it.closest('figure'));
    expect(inUse?.closest('figure')?.querySelector('img')).toHaveAttribute(
      'src',
      'https://files.test/scene-1.png?sig=1',
    );
    expect(screen.getByText('Preview').closest('figure')?.querySelector('img')).toHaveAttribute(
      'src',
      'https://files.test/scene-1-preview.png?sig=1',
    );
    expect(strip().querySelector('img')).toHaveAttribute(
      'src',
      'https://files.test/scene-1.png?sig=1',
    );
  });

  it('keeps the typed change and the earlier preview when the next one fails', async () => {
    const { show, user } = open(() => withFirst(triedScene()), {
      [TRY]: { status: 202, body: withFirst(triedScene({ state: 'RUNNING', note: 'Mưa' })) },
    });
    await user.clear(await field());
    await user.type(await field(), 'Mưa');
    await user.click(await draw());
    await waitFor(() => expect(strip()).toHaveTextContent('Drawing a preview'));

    const failed = triedScene({ failureCode: 'image_refused', tries: 3 });
    show(withFirst({ ...failed, preview: { ...failed.preview!, failedChange: 'Mưa' } }));

    expect(await screen.findByText(/Its credits were given back/)).toBeInTheDocument();
    expect(screen.getByText('The preview of scene 1 could not be drawn.')).toBeInTheDocument();
    expect(await field()).toHaveValue('Mưa');
    expect(strip()).toHaveTextContent('Preview not drawn');
    expect(await shoot()).not.toHaveAttribute('aria-disabled', 'true');
  });

  it('offers the change that failed again after the page was left, not the one drawn before', async () => {
    const failed = triedScene({ failureCode: 'image_refused', tries: 3 });
    const { sent, user } = open(
      () => withFirst({ ...failed, preview: { ...failed.preview!, failedChange: 'Mưa' } }),
      { [TRY]: { status: 202, body: withFirst(triedScene({ state: 'RUNNING' })) } },
    );
    expect(await field()).toHaveValue('Mưa');

    await user.click(await draw());

    await waitFor(() => expect(sent()).toEqual([{ change: 'Mưa', after: 3, credits: 40 }]));
  });

  it('says before the press which new look comes along', async () => {
    const { show } = open(() => withFirst({ ...shotScene(1), newLooks: ['c1', 'p1'] }));

    expect(await field()).toHaveAccessibleDescription(/new look of Mây, Bến Sậy/);

    show(finishedFilm());
    await waitFor(async () => expect(await field()).not.toHaveAccessibleDescription(/new look of/));
  });

  it('waits with a reason while the scene is shot or the film is put together', async () => {
    const shooting = triedScene();
    shooting.clip = { ...shooting.clip, state: 'RUNNING', retryCredits: NONE };
    const { sent, show, user } = open(() => withFirst({ ...shooting, changeCredits: NONE }));

    expect(await screen.findByText(/You can try a change once it is done/)).toBeInTheDocument();
    await user.click(await draw());
    await user.click(await shoot());

    show(withFirst(triedScene(), { status: 'FINISHING', choosable: false }));
    expect(await screen.findByText(/put together before trying a change/)).toBeInTheDocument();
    await user.click(await draw());
    await user.click(await shoot());
    expect(sent()).toEqual([]);
  });

  it('is not sent again after a lost answer when the preview is being drawn', async () => {
    let current = finishedFilm();
    const { sent, user } = open(() => current, {
      [TRY]: () => {
        current = withFirst(drawing);
        return { status: 502 };
      },
    });
    await user.type(await field(), 'Đèn đỏ');
    await user.click(await draw());

    await waitFor(() => expect(strip()).toHaveTextContent('Drawing a preview'));
    expect(screen.queryByRole('alert')).toBeNull();
    expect(sent()).toHaveLength(1);
  });

  it('is read while the preview is on its way and not once it is drawn', () => {
    expect(pollInterval(withFirst(drawing))).toBe(4000);
    expect(pollInterval(withFirst(triedScene({ state: 'RUNNING' })))).toBe(4000);
    expect(pollInterval(withFirst(triedScene()))).toBe(false);
  });
});

describe('a clip shot from the preview', () => {
  const waiting = triedScene();
  waiting.clip = { ...waiting.clip, state: 'PENDING', retryCredits: NONE };

  it('is asked for once with that preview and says when it is ready', async () => {
    const { sent, show, user } = open(() => withFirst(triedScene()), {
      [RESHOOT]: { status: 202, body: withFirst(waiting) },
    });
    expect(await shoot()).toHaveTextContent('270');

    await user.dblClick(await shoot());

    await waitFor(() => expect(strip()).toHaveTextContent('Waiting to be shot again'));
    expect(sent()).toEqual([
      { scenes: [{ sceneId: 's1', after: 1, preview: 'v1' }], credits: 270 },
    ]);

    const shot = shotScene(1, 2);
    const [first, second] = shot.takes;
    show(withFirst({ ...shot, takes: [first!, { ...second!, change: 'Đèn đỏ' }] }));
    expect(
      await screen.findByText('Scene 1 was shot again from the new picture.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('list', { name: 'Takes' })).toHaveTextContent('Change: Đèn đỏ');
    expect(screen.queryByRole('button', { name: /from the new picture/ })).toBeNull();
  });

  it('takes along the direction typed for the next take', async () => {
    const { sent, user } = open(() => withFirst(triedScene()), {
      [RESHOOT]: { status: 202, body: withFirst(waiting) },
    });
    await user.type(await screen.findByRole('textbox', { name: /Direction for/ }), 'Chậm lại');

    await user.click(await shoot());

    await waitFor(() =>
      expect(sent()).toEqual([
        {
          scenes: [{ sceneId: 's1', after: 1, note: 'Chậm lại', preview: 'v1' }],
          credits: 270,
        },
      ]),
    );
  });

  it('is not called failed after a lost answer when the scene is being shot', async () => {
    let current = withFirst(triedScene());
    const { sent, user } = open(() => current, {
      [RESHOOT]: () => {
        current = withFirst(waiting);
        return { status: 502 };
      },
    });

    await user.click(await shoot());

    await waitFor(() => expect(strip()).toHaveTextContent('Waiting to be shot again'));
    expect(screen.queryByRole('alert')).toBeNull();
    expect(sent()).toHaveLength(1);
  });
});

describe('another look in a finished film', () => {
  const cast = (over: Partial<Film['characters'][number]['picture']> = {}, credits = 120) => {
    const made = finishedFilm();
    return made.characters.map((it) => ({
      ...it,
      picture: { ...it.picture, ...over },
      lookCredits: credits,
    }));
  };
  const look = () => screen.findByRole('textbox', { name: 'Look of Mây' });
  const tryLook = () =>
    screen.findByRole('button', { name: /^(Try it|Drawing the preview).* of Mây/ });

  it('is tried in every scene at one price, shoots nothing and says when it is done', async () => {
    const wished = finishedFilm({
      characters: cast({ state: 'RUNNING' }, NONE),
      scenes: [drawing, shotScene(2)],
    });
    const { sent, show, user } = open(() => finishedFilm({ characters: cast() }), {
      [LOOKS]: { status: 202, body: wished },
    });
    await user.click(await screen.findByRole('tab', { name: 'Cast and places' }));
    expect(screen.getAllByText(/No clip is shot again/)).not.toHaveLength(0);

    await user.type(await look(), 'Áo mưa xanh');
    expect(await tryLook()).toHaveTextContent('120');
    await user.click(await tryLook());

    await waitFor(() =>
      expect(sent()).toEqual([{ subjectId: 'c1', change: 'Áo mưa xanh', after: 1, credits: 120 }]),
    );
    expect(await screen.findAllByText('The previews of these scenes are being drawn.')).not.toEqual(
      [],
    );
    expect(await look()).toHaveValue('Áo mưa xanh');

    show(
      finishedFilm({
        characters: cast({ tries: 2, note: 'Áo mưa xanh' }),
        scenes: [triedScene(), shotScene(2)],
      }),
    );
    expect(
      await screen.findByText('The new look of Mây was tried in the scenes.'),
    ).toBeInTheDocument();
  });

  it('names the scenes that do not show it yet and says which previews it replaces', async () => {
    open(() =>
      finishedFilm({
        characters: cast({ tries: 2, note: 'Áo mưa xanh' }),
        scenes: [
          { ...triedScene(), newLooks: ['c1'] },
          { ...shotScene(2), newLooks: ['c1'] },
        ],
      }),
    );
    await userEvent.setup().click(await screen.findByRole('tab', { name: 'Cast and places' }));

    expect(await look()).toHaveAccessibleDescription(/previews these scenes have now are replaced/);
    expect(screen.getByText(/Not in the look in use yet: scenes 2\./)).toBeInTheDocument();
  });

  it('keeps the typed look when its sample picture could not be drawn', async () => {
    const { show, user } = open(() => finishedFilm({ characters: cast() }), {
      [LOOKS]: {
        status: 202,
        body: finishedFilm({ characters: cast({ state: 'RUNNING' }, NONE) }),
      },
    });
    await user.click(await screen.findByRole('tab', { name: 'Cast and places' }));
    await user.type(await look(), 'Áo mưa xanh');
    await user.click(await tryLook());
    await screen.findAllByText('The previews of these scenes are being drawn.');

    show(finishedFilm({ characters: cast({ tries: 2, failureCode: 'image_refused' }) }));

    expect(
      await screen.findByText('The new look of Mây could not be tried everywhere.'),
    ).toBeInTheDocument();
    expect(await look()).toHaveValue('Áo mưa xanh');
    expect(await tryLook()).not.toHaveAttribute('aria-disabled', 'true');
  });
});
