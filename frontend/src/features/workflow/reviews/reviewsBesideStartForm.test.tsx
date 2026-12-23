import { setToken, type WorkflowResponse } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, settled, stubApi } from '../../../test/fakeApi';
import { WorkflowDetailPage } from '../WorkflowDetailPage';

// The other tests of the page mock the reviews away; here the real panel fails next to the form.

const API = '/api/v1/workflows/w1';
const DOWN = { status: 500, body: { status: 500 } };
const ECHO: WorkflowResponse = {
  id: 'w1',
  name: 'Echo Demo',
  visibility: 'public',
  available: true,
  allowFork: false,
  generateInsight: false,
  forkCount: 0,
  bookmarked: false,
  owned: false,
  startInput: 'text',
  inputFields: [],
  steps: [{ id: 'ws1', stepOrder: 1, name: 'Echo', type: 'echo', mode: 'inline' }],
};

describe('reviews beside the start form', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('keeps the start form usable when every reviews request fails', async () => {
    const calls = stubApi({
      [`GET ${API}`]: { status: 200, body: ECHO },
      'GET /api/v1/capabilities': {
        status: 200,
        body: { mediaEnabled: true, adVideoEnabled: false },
      },
      [`GET ${API}/reviews`]: DOWN,
      [`GET ${API}/reviews/mine`]: DOWN,
      [`GET ${API}/reviews/summary`]: DOWN,
      [`POST ${API}/runs`]: { status: 202, body: { id: 'run-1' } },
    });
    const { queryClient } = renderRoute(
      '/workflows/:id',
      '/workflows/w1',
      <WorkflowDetailPage />,
      <Route path="/workflows/:id/runs/:runId" element={<p>Run page</p>} />,
    );
    const reviews = await screen.findByRole('region', { name: 'Reviews' });
    await settled(queryClient);

    expect(within(reviews).getByText('Could not load review summary.')).toBeInTheDocument();
    expect(within(reviews).getByRole('button', { name: 'Retry' })).toBeInTheDocument();

    const form = screen.getByRole('form');
    expect(within(form).queryByRole('alert')).not.toBeInTheDocument();
    await userEvent.type(within(form).getByRole('textbox'), 'hello');
    await userEvent.click(within(form).getByRole('button'));

    expect(await screen.findByText('Run page')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ input: 'hello' });
  });
});
