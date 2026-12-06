import type { WorkflowResponse } from '@flow-cortex/api-client';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, stubApi, type FakeReply } from '../../test/fakeApi';
import { ForkButton, ForkedFromLink } from './ForkButton';

const SOURCE: WorkflowResponse = {
  id: 'w1',
  name: 'Shared flow',
  visibility: 'public',
  available: true,
  allowFork: true,
  forkCount: 0,
  generateInsight: false,
  bookmarked: false,
  owned: false,
  startInput: 'text',
  steps: [],
};

const FORK = 'POST /api/v1/workflows/w1/fork';

function renderFork(workflow: WorkflowResponse, productVideo = false) {
  return renderRoute(
    '/',
    '/',
    <ForkButton workflow={workflow} productVideo={productVideo} />,
    <Route path="/workflows/:id" element={<p>Opened draft</p>} />,
  );
}

describe('ForkButton', () => {
  it.each([
    ['not owned, copying on, regular', false, true, false, true],
    ['owned', true, true, false, false],
    ['copying off', false, false, false, false],
    ['Product Video', false, true, true, false],
  ])('shows the Fork button for %s: %s', (_label, owned, allowFork, productVideo, shown) => {
    stubApi({});
    renderFork({ ...SOURCE, owned, allowFork }, productVideo);

    expect(screen.queryByRole('button', { name: 'Fork' }) !== null).toBe(shown);
  });

  it('opens the new draft after a 201', async () => {
    const user = userEvent.setup();
    stubApi({
      [FORK]: { status: 201, body: { ...SOURCE, id: 'n1', owned: true } },
      'GET /api/v1/workflows': { status: 200, body: [] },
    });
    renderFork(SOURCE);

    await user.click(screen.getByRole('button', { name: 'Fork' }));

    expect(await screen.findByText('Opened draft')).toBeInTheDocument();
  });

  it('links to the source of a forked workflow', () => {
    renderRoute('/', '/', <ForkedFromLink workflow={{ ...SOURCE, forkedFromId: 's9' }} />);

    expect(screen.getByRole('link', { name: 'Forked from' })).toHaveAttribute(
      'href',
      '/workflows/s9',
    );
  });

  it('is busy while pending and sends no second request', async () => {
    const user = userEvent.setup();
    let answer: (reply: FakeReply) => void = () => {};
    const calls = stubApi({
      [FORK]: () => new Promise<FakeReply>((resolve) => (answer = resolve)),
    });
    renderFork(SOURCE);

    await user.click(screen.getByRole('button', { name: 'Fork' }));
    const busy = screen.getByRole('button', { name: 'Copying...' });
    expect(busy).toHaveAttribute('aria-busy', 'true');
    await user.click(busy);

    expect(calls.filter((call) => call.method === 'POST')).toHaveLength(1);
    answer({ status: 500, body: { status: 500 } });
    await screen.findByRole('alert');
  });

  it('shows the alert and enables the button again after a 500', async () => {
    const user = userEvent.setup();
    stubApi({ [FORK]: { status: 500, body: { status: 500 } } });
    renderFork(SOURCE);

    await user.click(screen.getByRole('button', { name: 'Fork' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Could not copy this workflow.');
    await waitFor(() => expect(screen.getByRole('button', { name: 'Fork' })).toBeEnabled());
  });
});
