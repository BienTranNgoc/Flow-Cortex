import { screen } from '@testing-library/react';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { FilmFeatureGate } from './FilmFeatureGate';

function open(filmStudio: boolean) {
  stubApi({ 'GET /api/v1/features': { status: 200, body: { filmStudio } } });
  renderRoute(
    '/films',
    '/films',
    <FilmFeatureGate>
      <p>the page</p>
    </FilmFeatureGate>,
  );
}

describe('FilmFeatureGate', () => {
  it('says in one sentence that film studio is closed, with no retry', async () => {
    open(false);

    expect(
      await screen.findByText('Film studio is not open for this account.'),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
    expect(screen.queryByText('the page')).not.toBeInTheDocument();
  });

  it('opens the page while the switch is on', async () => {
    open(true);

    expect(await screen.findByText('the page')).toBeInTheDocument();
  });
});
