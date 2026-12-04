import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { stubBuilderApi, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [{ id: 'a', type: 'echo', name: 'A' }];

describe('publish a draft', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  const open = () => {
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    return userEvent.setup();
  };
  const dialog = (name: string) => screen.findByRole('dialog', { name });

  it('sends only {"status":"published"} for a ready draft', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await screen.findByText('Ready to run');

    await user.click(await screen.findByRole('button', { name: 'Publish' }));
    await user.click(
      within(await dialog('Publish this workflow?')).getByRole('button', { name: 'Publish' }),
    );

    await waitFor(() =>
      expect(writes(calls)).toEqual([
        { method: 'PATCH', path: '/api/v1/workflows/w1', body: { status: 'published' } },
      ]),
    );
    expect(await screen.findByRole('button', { name: 'Unpublish' })).toBeInTheDocument();
  });

  it('is aria-disabled with the fault count when the draft is not ready, and opens no dialog', async () => {
    const { calls } = stubBuilderApi({
      steps: STEPS,
      readiness: {
        ready: false,
        unavailableTypes: [],
        faults: [{ stepOrder: 1, stepId: 'a', kind: 'INCOMPLETE', message: 'is empty' }],
      },
    });
    const user = open();
    await screen.findByText('1 thing to fix');

    const publish = screen.getByRole('button', { name: 'Publish' });
    await user.click(publish);

    expect(publish).toHaveAttribute('aria-disabled', 'true');
    expect(publish).toHaveAccessibleDescription('1 thing to fix first');
    expect(screen.queryByRole('dialog', { name: 'Publish this workflow?' })).toBeNull();
    expect(writes(calls)).toEqual([]);
  });

  it('shows the cost line at 12 credits and none without a cost', async () => {
    stubBuilderApi({ steps: STEPS, estimatedCredits: 12 });
    const user = open();
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Publish' }));

    expect(await screen.findByText('A run costs about 12 credits')).toBeInTheDocument();
  });

  it('shows no cost line when credits are off', async () => {
    stubBuilderApi({ steps: STEPS });
    const user = open();
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Publish' }));
    await dialog('Publish this workflow?');

    expect(screen.queryByText(/A run costs about/)).toBeNull();
  });

  it('unpublishes a published workflow with {"status":"draft"} after a confirmation', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS, status: 'published' });
    const user = open();

    await user.click(await screen.findByRole('button', { name: 'Unpublish' }));
    expect(writes(calls)).toEqual([]);
    await user.click(
      within(await dialog('Unpublish this workflow?')).getByRole('button', { name: 'Unpublish' }),
    );

    await waitFor(() =>
      expect(writes(calls)).toEqual([
        { method: 'PATCH', path: '/api/v1/workflows/w1', body: { status: 'draft' } },
      ]),
    );
  });

  it('sends one request for two presses of Publish', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: (call) => (call.method === 'PATCH' ? gate.then(() => undefined) : undefined),
    });
    const user = open();
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Publish' }));
    const confirm = within(await dialog('Publish this workflow?')).getByRole('button', {
      name: 'Publish',
    });

    // The request is still out when the second press lands.
    await user.dblClick(confirm);
    release();

    await waitFor(() => expect(screen.queryByRole('button', { name: 'Unpublish' })).not.toBeNull());
    expect(writes(calls)).toHaveLength(1);
  });
});
