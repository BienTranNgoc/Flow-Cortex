import type { Film } from '@flow-cortex/api-client';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { FilmPage } from './FilmPage';
import { castFilm, FILM_PATH, redoableFilm, redoableScene } from './filmTestKit';

const LOOKS = `POST ${FILM_PATH}/looks`;
const SHEET = `POST ${FILM_PATH}/items/c1/redo`;

async function openCast(read: () => Film, routes: Record<string, Handler> = {}) {
  const calls = stubApi({
    [`GET ${FILM_PATH}`]: () => ({ status: 200, body: read() }),
    ...routes,
  });
  renderRoute('/films/:id', '/films/f1', <FilmPage />);
  const user = userEvent.setup();
  await user.click(await screen.findByRole('tab', { name: 'Cast and places' }));
  return { calls, user };
}

const posts = (calls: { method: string; body: unknown }[]) =>
  calls.filter((call) => call.method === 'POST').map((call) => call.body);
const field = () => screen.getByRole('textbox', { name: 'Look of Mây' });
const everywhere = () => screen.getByRole('button', { name: /Change it in scenes: 2 of Mây/ });
const only = () => screen.getByRole('button', { name: /Redraw only the sample picture of Mây/ });
const allField = () => screen.getByRole('textbox', { name: 'A change for all scenes' });

describe('FilmPage look of a character or place', () => {
  it('changes the look in every scene for the price of the sheet and its pictures', async () => {
    const { calls, user } = await openCast(() => castFilm(), {
      [LOOKS]: { status: 202, body: castFilm() },
    });
    expect(screen.getAllByText(/replaces the pictures of these scenes/)).toHaveLength(2);
    expect(screen.getAllByText(/marked as drawn from the earlier version/)).toHaveLength(2);

    await user.type(field(), 'Áo mưa xanh');
    expect(everywhere()).toHaveTextContent('36');
    await user.click(everywhere());

    await waitFor(() =>
      expect(posts(calls)).toEqual([
        { subjectId: 'c1', change: 'Áo mưa xanh', after: 1, credits: 36 },
      ]),
    );
  });

  it('lists each character and place with its scenes, its picture and the price of a redo', async () => {
    await openCast(() =>
      castFilm({ scenes: [redoableScene(1), redoableScene(2, { characterIds: [] })] }),
    );
    const entry = (name: string) => {
      const item = screen.getByRole('heading', { level: 4, name }).closest('li');
      return {
        scenes: item?.querySelector('h4 + p')?.textContent,
        image: item?.querySelector('img'),
      };
    };

    // Only the sheet of a character is cropped to its face.
    expect(entry('Mây').scenes).toBe('Scenes 1');
    expect(entry('Mây').image).toHaveAttribute('src', 'https://files.test/c.png');
    expect(entry('Mây').image).toHaveClass('film-pic--face');
    expect(entry('Bến Sậy').scenes).toBe('Scenes 1, 2');
    expect(entry('Bến Sậy').image).toHaveAttribute('src', 'https://files.test/p.png');
    expect(entry('Bến Sậy').image).not.toHaveClass('film-pic--face');
    expect(only()).toHaveTextContent('12 credits');
    expect(
      screen.getByRole('button', { name: /Redraw only the sample picture of Bến Sậy/ }),
    ).toHaveTextContent('12 credits');
  });

  it('keeps the changes of each character and place behind its own summary', async () => {
    await openCast(() => castFilm());

    const summary = screen.getByText('Change Mây');
    expect(summary.closest('details')).not.toHaveAttribute('open');
    expect(summary.closest('details')).toContainElement(field());
  });

  it('waits on an empty or unchanged look and says why', async () => {
    const made = castFilm();
    const noted = castFilm({
      characters: made.characters.map((it) => ({
        ...it,
        picture: { ...it.picture, note: 'Áo mưa xanh' },
      })),
    });
    const { calls, user } = await openCast(() => noted);

    expect(field()).toHaveValue('Áo mưa xanh');
    expect(screen.getByText(/Write something other than the look in use/)).toBeInTheDocument();
    await user.click(everywhere());
    await user.clear(field());
    expect(screen.getAllByText(/Write the new look/)).not.toHaveLength(0);
    expect(everywhere()).toHaveAttribute('aria-disabled', 'true');
    await user.click(everywhere());

    expect(posts(calls)).toEqual([]);
  });

  it('has no price and waits while a picture that shows it cannot be drawn', async () => {
    const second = redoableScene(2);
    const { retryCredits: _, ...picture } = second.picture;
    const partly = castFilm({ scenes: [redoableScene(1), { ...second, picture }] });
    const { calls, user } = await openCast(() => partly);

    await user.type(field(), 'Áo đỏ');
    expect(everywhere()).not.toHaveTextContent(/credits/);
    expect(screen.getByText(/not everything is ready/)).toBeInTheDocument();
    await user.click(everywhere());

    expect(posts(calls)).toEqual([]);
  });

  it('redraws only the sheet with the note and keeps the focus', async () => {
    const running = castFilm({
      offers: [],
      characters: [
        {
          id: 'c1',
          name: 'Mây',
          picture: { state: 'RUNNING', url: 'https://files.test/c.png', tries: 2, behind: false },
        },
      ],
    });
    const { calls, user } = await openCast(() => castFilm(), {
      [SHEET]: { status: 202, body: running },
    });

    await user.type(field(), 'Áo đỏ');
    const button = only();
    await user.click(button);

    await waitFor(() => expect(button).toHaveTextContent('Redrawing the sample picture'));
    expect(button).toHaveFocus();
    expect(posts(calls)).toEqual([{ kind: 'CHARACTER', note: 'Áo đỏ', after: 1, credits: 12 }]);
  });

  it('judges a lost look by its subject, not by a picture drawn meanwhile', async () => {
    let current = castFilm();
    const { user } = await openCast(() => current, {
      [LOOKS]: () => {
        current = castFilm({
          scenes: [
            redoableScene(1, { picture: { state: 'RUNNING', tries: 2, behind: false } }),
            redoableScene(2),
          ],
        });
        return { status: 502 };
      },
    });

    await user.type(field(), 'Áo đỏ');
    await user.click(everywhere());

    expect(await screen.findByRole('alert')).toHaveTextContent(/did not go through/);
  });
});

describe('FilmPage one change for all scenes', () => {
  it('sends one change for the tried pictures that have another one', async () => {
    const warm = redoableScene(1);
    const mixed = castFilm({
      scenes: [{ ...warm, picture: { ...warm.picture, allScenes: 'Màu ấm' } }, redoableScene(2)],
    });
    const { calls, user } = await openCast(() => mixed, {
      [LOOKS]: { status: 202, body: mixed },
    });
    expect(allField()).toHaveValue('');
    expect(screen.getByText(/Write the change for all scenes/)).toBeInTheDocument();

    await user.type(allField(), 'màu ấm');
    const button = screen.getByRole('button', { name: /Redraw scene pictures: 1/ });
    expect(button).toHaveTextContent('12');
    await user.click(button);

    await waitFor(() => expect(posts(calls)).toEqual([{ change: 'màu ấm', credits: 12 }]));
  });

  it('starts from the text all pictures carry and waits while it is unchanged', async () => {
    const scenes = [1, 2].map((n) => {
      const made = redoableScene(n);
      return { ...made, picture: { ...made.picture, allScenes: 'Màu ấm' } };
    });
    await openCast(() => castFilm({ scenes }));

    expect(allField()).toHaveValue('Màu ấm');
    expect(screen.getByText(/already has this change/)).toBeInTheDocument();
  });

  it('is not offered when no sheet can be changed', async () => {
    await openCast(() => redoableFilm());

    expect(screen.queryByRole('textbox', { name: 'A change for all scenes' })).toBeNull();
    expect(screen.queryByRole('textbox', { name: 'Look of Mây' })).toBeNull();
  });
});

describe('FilmPage picture behind its subject', () => {
  it('marks it in the strip and in the scene, and stops nothing', async () => {
    const made = redoableScene(1);
    const behind = redoableFilm({
      scenes: [{ ...made, picture: { ...made.picture, behind: true } }],
    });
    stubApi({ [`GET ${FILM_PATH}`]: { status: 200, body: behind } });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);

    expect(await screen.findByText('Earlier version')).toBeInTheDocument();
    expect(screen.getByText(/redrawn after this picture/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Shoot 12 seconds/ })).not.toHaveAttribute(
      'aria-disabled',
      'true',
    );
  });
});
