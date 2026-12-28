import type { Film } from '@flow-cortex/api-client';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { FilmPage } from './FilmPage';
import { failedAlone, film, FILM_PATH, redoableScene } from './filmTestKit';

const SHOT = { state: 'DONE', tries: 1, behind: false } as const;

/** A shoot at rest: scene 1 failed and scene 2 is shot. */
function partShot(over: Partial<Film> = {}): Film {
  return film({
    offers: [{ action: 'RESUME', credits: 270 }],
    scenes: [redoableScene(1, { clip: failedAlone }), redoableScene(2, { clip: SHOT })],
    ...over,
  });
}

function open(body: Film) {
  const calls = stubApi({ [`GET ${FILM_PATH}`]: { status: 200, body } });
  renderRoute('/films/:id', '/films/f1', <FilmPage />);
  return { calls, user: userEvent.setup() };
}

describe('FilmPage change of a partly shot film', () => {
  it('says that a new picture is used only when the scene is shot', async () => {
    open(partShot());

    expect(await screen.findByText(/only used when this scene is shot/)).toBeInTheDocument();
  });

  it('holds the resume and re-shoot presses and claims no shooting', async () => {
    const changing = partShot({
      offers: [],
      scenes: [
        redoableScene(1, {
          clip: failedAlone,
          picture: { state: 'RUNNING', tries: 2, behind: false },
        }),
        redoableScene(2, { clip: SHOT }),
      ],
    });
    const { calls, user } = open(changing);

    const resume = await screen.findByRole('button', { name: /Continue shooting/ });
    const again = screen.getByRole('button', { name: /Shoot scene 1 again/ });
    expect(resume).toHaveAttribute('aria-disabled', 'true');
    expect(resume).toHaveAccessibleDescription(/Wait until the change is made/);
    expect(again).toHaveAttribute('aria-disabled', 'true');
    expect(again).toHaveAccessibleDescription(/Wait until the change is made/);
    expect(screen.queryByRole('button', { name: /Shoot 12 seconds/ })).toBeNull();
    expect(screen.queryByText(/the shoot goes on/)).toBeNull();
    await user.click(resume);
    await user.click(again);

    expect(calls.filter((call) => call.method === 'POST')).toEqual([]);
  });
});
