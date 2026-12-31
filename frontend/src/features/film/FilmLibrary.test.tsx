import { screen, waitFor, within } from '@testing-library/react';

import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, settled, stubApi } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { FilmMenu } from './FilmMenu';
import { FilmSamplePage } from './FilmSamplePage';
import { FilmStartPage } from './FilmStartPage';
import { film, FILM_PATH, finishedFilm, scene, shotScene } from './filmTestKit';

let restoreDialog: () => void;
beforeEach(() => {
  restoreDialog = stubModalDialog();
});
afterEach(() => restoreDialog());

const SAMPLE = {
  id: 'f9',
  name: 'Chuyến tàu',
  story: 'A train at harvest time',
  style: 'folk',
  frame: '9:16',
  characters: [],
  places: [],
  scenes: [],
};

const TRASH_OPEN = { 'GET /api/v1/features': { status: 200, body: { trash: true } } };

describe('film shelves, menu and samples', () => {
  it('lists the samples and the films with their status', async () => {
    stubApi({
      'GET /api/v1/films/samples': {
        status: 200,
        body: {
          samples: [
            { id: 'f9', name: 'Chuyến tàu', style: '2d', seconds: 44 },
            { id: 'f3', name: 'Áo mới', style: '3d', seconds: 30 },
          ],
        },
      },
      'GET /api/v1/films': {
        status: 200,
        body: {
          films: [{ id: 'f1', title: 'Ngọn đèn', status: 'DONE', clipsDone: 2, clipsTotal: 2 }],
        },
      },
    });
    renderRoute('/films', '/films', <FilmStartPage />);

    expect(await screen.findByRole('link', { name: /Chuyến tàu/ })).toHaveAttribute(
      'href',
      '/films/samples/f9',
    );
    const samples = within(screen.getByRole('region', { name: 'Sample films' }));
    expect(samples.getAllByRole('link').map((link) => link.getAttribute('href'))).toEqual([
      '/films/samples/f9',
      '/films/samples/f3',
    ]);
    expect(await screen.findByRole('link', { name: /Ngọn đèn/ })).toHaveAttribute(
      'href',
      '/films/f1',
    );
  });

  it('has no section of samples while there are none', async () => {
    stubApi({
      'GET /api/v1/films/samples': { status: 200, body: { samples: [] } },
      'GET /api/v1/films': {
        status: 200,
        body: { films: [{ id: 'f1', title: 'Đèn', status: 'DONE', clipsDone: 2, clipsTotal: 2 }] },
      },
    });
    const { queryClient } = renderRoute('/films', '/films', <FilmStartPage />);
    await settled(queryClient);

    expect(await screen.findByRole('heading', { name: 'Your films' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Sample films' })).not.toBeInTheDocument();
  });

  it('warns before moving a film being shot to Trash and then leaves its page', async () => {
    const calls = stubApi({ ...TRASH_OPEN, [`DELETE ${FILM_PATH}`]: { status: 204 } });
    renderRoute(
      '/films/:id',
      '/films/f1',
      <FilmMenu film={film({ status: 'SHOOTING' })} />,
      <Route path="/films" element={<p>start page</p>} />,
    );
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'More actions' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Move to Trash' }));
    expect(screen.getByText(/charged as usual/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Move to Trash' }));

    expect(await screen.findByText('start page')).toBeInTheDocument();
    expect(calls.map((call) => call.method)).toContain('DELETE');
  });

  it('says that a storyboard item being made is still charged', async () => {
    stubApi(TRASH_OPEN);
    const making = scene(1, { picture: { ...scene(1).picture, state: 'RUNNING' } });
    renderRoute('/', '/', <FilmMenu film={film({ status: 'STORYBOARD', scenes: [making] })} />);
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'More actions' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Move to Trash' }));

    expect(screen.getByText(/charged as usual/)).toBeInTheDocument();
  });

  it.each([
    ['RUNNING', true],
    // It has not started, so it will not be made nor charged.
    ['PENDING', false],
  ] as const)('of a finished film warns of a clip that is %s: %s', async (state, warns) => {
    stubApi(TRASH_OPEN);
    const again = finishedFilm({ scenes: [shotScene(1, 1, 1, { state }), shotScene(2)] });
    renderRoute('/', '/', <FilmMenu film={again} />);
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'More actions' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Move to Trash' }));

    expect(screen.queryByText(/charged as usual/) !== null).toBe(warns);
  });

  it('offers only the rename while the Trash is closed, and starts in the name', async () => {
    const calls = stubApi({
      'GET /api/v1/features': { status: 200, body: { trash: false } },
      [`PATCH ${FILM_PATH}`]: { status: 200, body: film() },
    });
    const { queryClient } = renderRoute('/', '/', <FilmMenu film={film()} />);
    await settled(queryClient);
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'More actions' }));
    expect(screen.queryByRole('menuitem', { name: 'Move to Trash' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('menuitem', { name: 'Rename' }));
    const name = screen.getByRole('textbox', { name: 'Film name' });
    expect(name).toHaveFocus();
    await user.clear(name);
    await user.type(name, 'Bến sông{Enter}');

    await waitFor(() =>
      expect(calls).toContainEqual(
        expect.objectContaining({ method: 'PATCH', body: { title: 'Bến sông' } }),
      ),
    );
  });

  it('hands the story, style and frame of a sample to the start form', async () => {
    stubApi({
      'GET /api/v1/films/samples/f9': { status: 200, body: SAMPLE },
      'GET /api/v1/films/estimate': {
        status: 200,
        body: { expectedCredits: 130, highestCredits: 300, shootSecondCredits: 9 },
      },
    });
    renderRoute(
      '/films/samples/:id',
      '/films/samples/f9',
      <FilmSamplePage />,
      <Route path="/films" element={<FilmStartPage />} />,
    );

    await userEvent.setup().click(await screen.findByRole('button', { name: 'Use this story' }));

    expect(screen.getByRole('textbox', { name: 'Story' })).toHaveValue('A train at harvest time');
    expect(screen.getByRole('button', { name: 'Style: Folk print' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /9:16/ })).toBeInTheDocument();
    await waitFor(() =>
      expect(screen.getByRole('button', { name: /^Make the storyboard/ })).toHaveTextContent(
        '130 credits',
      ),
    );
  });
});
