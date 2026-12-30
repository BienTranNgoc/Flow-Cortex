import type { Film } from '@flow-cortex/api-client';
import { screen } from '@testing-library/react';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { FilmPage } from './FilmPage';
import { film, FILM_PATH, NONE, scene } from './filmTestKit';

function open(current: Film) {
  stubApi({ [`GET ${FILM_PATH}`]: { status: 200, body: current } });
  renderRoute('/films/:id', '/films/f1', <FilmPage />);
}

const heading = (name: string) => screen.queryByRole('heading', { name });

describe('the price card before the shoot', () => {
  it.each(['STORYBOARD', 'RESUME'] as const)(
    'calls a %s price the rest of the storyboard, with shooting apart',
    async (action) => {
      open(
        film({
          offers: [{ action, credits: 40 }],
          shootCredits: 540,
          progress: { storyboardDone: 3, storyboardTotal: 6, clipsDone: 0, clipsTotal: 2 },
        }),
      );

      expect(await screen.findByText(/Shooting is priced separately: 540/)).toBeInTheDocument();
      expect(heading('The rest of the storyboard')).toBeInTheDocument();
      expect(heading('From storyboard to film')).not.toBeInTheDocument();
    },
  );

  it('shows the parts of the shoot and then the total', async () => {
    open(film({ shootClipCredits: 480, shootFinishCredits: 60 }));

    expect(await screen.findByText('Clips: 2, 12 seconds in all')).toBeInTheDocument();
    expect(screen.getByText('480 credits')).toBeInTheDocument();
    expect(
      screen.getByText('Finishing: voices, joining, sound level and captions'),
    ).toBeInTheDocument();
    expect(screen.getByText('60 credits')).toBeInTheDocument();
    expect(screen.getByText('540 credits', { selector: 'dd' })).toBeInTheDocument();
  });

  it('shows the parts of a resumed shoot for the clips still to make', async () => {
    open(
      film({
        offers: [{ action: 'RESUME', credits: 300 }],
        scenes: [
          scene(1, {
            clip: { state: 'DONE', url: NONE, failureCode: NONE, tries: 1, behind: false },
          }),
          scene(2, {
            clip: { state: 'FAILED', url: NONE, failureCode: NONE, tries: 1, behind: false },
          }),
        ],
        shootClipCredits: 240,
        shootFinishCredits: 60,
        progress: { storyboardDone: 6, storyboardTotal: 6, clipsDone: 1, clipsTotal: 2 },
      }),
    );

    expect(await screen.findByText('Clips: 1, 6 seconds in all')).toBeInTheDocument();
    expect(screen.getByText('Shot 1 of 2 scenes')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^Continue shooting/ })).toHaveTextContent(
      '300 credits',
    );
  });

  it.each([
    ['calm', 'Background music: calm'],
    ['own', 'Background music: your own music'],
    [NONE, 'This film will have no background music.'],
  ])('says before the press what music the film gets, for %j', async (music, said) => {
    open(film({ music }));

    expect(await screen.findByText(said)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^Shoot/ })).toBeInTheDocument();
  });

  it('shows no part when one is unknown', async () => {
    open(film({ shootClipCredits: 480, shootFinishCredits: NONE }));

    expect(await screen.findByText('Total, at most')).toBeInTheDocument();
    expect(screen.queryByText(/^Clips:/)).not.toBeInTheDocument();
    expect(screen.queryByText(/^Finishing:/)).not.toBeInTheDocument();
  });
});

describe('the note on a storyboard that waits for a press', () => {
  const waiting = (over: Partial<Film>, credits: number) =>
    film({ offers: [{ action: 'STORYBOARD', credits }], spentCredits: 100, ...over });

  it('says it costs more than agreed only above the ceiling', async () => {
    open(waiting({ ceilingCredits: 130 }, 40));

    expect(await screen.findByText(/costs more than you agreed to/)).toBeInTheDocument();
  });

  it.each([[200], [NONE]])('is neutral with a ceiling of %j', async (ceilingCredits) => {
    open(waiting({ ceilingCredits }, 40));

    expect(await screen.findByText(/Look at the price before going on/)).toBeInTheDocument();
    expect(screen.queryByText(/costs more than you agreed to/)).not.toBeInTheDocument();
  });

  it('says that the price is unknown', async () => {
    open(waiting({ ceilingCredits: 130 }, NONE));

    expect(
      await screen.findByText(/price of the rest of the storyboard is not known/),
    ).toBeInTheDocument();
  });
});
