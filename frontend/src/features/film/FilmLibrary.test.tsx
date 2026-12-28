import { screen } from '@testing-library/react';

import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { FilmMenu } from './FilmMenu';
import { FilmSamplePage } from './FilmSamplePage';
import { FilmStartPage } from './FilmStartPage';
import { film, FILM_PATH } from './filmTestKit';

let restoreDialog: () => void;
beforeEach(() => {
  restoreDialog = stubModalDialog();
});
afterEach(() => restoreDialog());

const SAMPLE = {
  id: 'f9',
  name: 'Chuyến tàu',
  story: 'A train at harvest time',
  style: '3d',
  frame: '16:9',
  characters: [],
  places: [],
  scenes: [],
};

describe('film shelves, menu and samples', () => {
  it('lists the samples and the films with their status', async () => {
    stubApi({
      'GET /api/v1/films/samples': {
        status: 200,
        body: { samples: [{ id: 'f9', name: 'Chuyến tàu', style: '2d', seconds: 44 }] },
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
    expect(screen.getByRole('link', { name: /Ngọn đèn/ })).toHaveAttribute('href', '/films/f1');
  });

  it('warns before moving a film being shot to Trash and then leaves its page', async () => {
    const calls = stubApi({ [`DELETE ${FILM_PATH}`]: { status: 204 } });
    renderRoute(
      '/films/:id',
      '/films/f1',
      <FilmMenu film={film({ status: 'SHOOTING' })} />,
      <Route path="/films" element={<p>start page</p>} />,
    );
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'More actions' }));
    await user.click(screen.getByRole('menuitem', { name: 'Move to Trash' }));
    expect(screen.getByText(/Scenes not started will not be shot/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Move to Trash' }));

    expect(await screen.findByText('start page')).toBeInTheDocument();
    expect(calls.map((call) => call.method)).toContain('DELETE');
  });

  it('hands the story of a sample to the start form', async () => {
    stubApi({ 'GET /api/v1/films/samples/f9': { status: 200, body: SAMPLE } });
    renderRoute(
      '/films/samples/:id',
      '/films/samples/f9',
      <FilmSamplePage />,
      <Route path="/films" element={<FilmStartPage />} />,
    );

    await userEvent.setup().click(await screen.findByRole('button', { name: 'Use this story' }));

    expect(screen.getByRole('textbox', { name: 'Story' })).toHaveValue('A train at harvest time');
  });
});
