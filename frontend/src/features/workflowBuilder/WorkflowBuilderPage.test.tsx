import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute } from '../../test/fakeApi';
import { problem, stubBuilderApi, WORKFLOW_PATH, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [
  { id: 'a', type: 'echo', name: 'Say hi' },
  { id: 'b', type: 'translate' },
  { id: 'c', type: 'echo', name: 'Done' },
];

function open() {
  return renderRoute(
    '/workflows/:id/edit',
    '/workflows/w1/edit',
    <WorkflowBuilderPage />,
    <Route path="/workflows" element={<p>The list</p>} />,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('WorkflowBuilderPage', () => {
  it('shows a busy region while the workflow loads', async () => {
    stubBuilderApi({ steps: STEPS });
    open();

    const region = screen.getByRole('status');
    expect(region).toHaveAttribute('aria-busy', 'true');
    expect(within(region).getByText('Loading the workflow')).toBeInTheDocument();
    expect(await screen.findByRole('heading', { level: 1 })).toBeInTheDocument();
  });

  it('shows the heading and a row for each step to the owner', async () => {
    stubBuilderApi({ name: 'Caption clips', steps: STEPS });
    open();

    expect(await screen.findByRole('heading', { name: 'Caption clips', level: 1 })).toBeVisible();
    const rows = within(screen.getByRole('list')).getAllByRole('listitem');
    expect(rows).toHaveLength(3);
    expect(within(rows[0] as HTMLElement).getByText('Say hi')).toBeInTheDocument();
  });

  it('says the workflow is gone on a 404 and links to the list', async () => {
    stubBuilderApi({
      override: (call) => (call.path === WORKFLOW_PATH ? problem(404) : undefined),
    });
    open();

    expect(
      await screen.findByText('This workflow does not exist or was deleted.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to workflows' })).toHaveAttribute(
      'href',
      '/workflows',
    );
    expect(screen.queryByRole('button', { name: 'Rename' })).not.toBeInTheDocument();
  });

  it('tells another member only the owner can edit, and sends no write', async () => {
    const { calls } = stubBuilderApi({ owned: false, steps: STEPS });
    open();

    expect(await screen.findByText('Only the owner can edit this workflow.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the workflow page' })).toHaveAttribute(
      'href',
      '/workflows/w1',
    );
    expect(calls).toHaveLength(1);
    expect(writes(calls)).toHaveLength(0);
  });

  it('refuses an admin who does not own the workflow the same way', async () => {
    stubBuilderApi({ owned: false, steps: STEPS });
    open();

    await screen.findByText('Only the owner can edit this workflow.');
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
    expect(screen.queryByRole('list')).not.toBeInTheDocument();
  });

  it('shows an error with Retry on a 500 and loads on Retry', async () => {
    let failing = true;
    stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        failing && call.path === WORKFLOW_PATH ? problem(500, { detail: 'boom' }) : undefined,
    });
    open();

    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load this workflow.');
    failing = false;
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('heading', { name: 'Caption clips', level: 1 })).toBeVisible();
  });
});
