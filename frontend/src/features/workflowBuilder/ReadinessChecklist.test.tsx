import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { stubBuilderApi } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [
  { id: 'a', type: 'echo', name: 'A' },
  { id: 'b', type: 'echo', name: 'Greet' },
  { id: 'c', type: 'echo', name: 'C' },
];

const READINESS_PATH = '/api/v1/workflows/w1/readiness';

describe('readiness checklist', () => {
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
  const readinessReads = (calls: { method: string; path: string }[]) =>
    calls.filter((call) => call.method === 'GET' && call.path === READINESS_PATH).length;

  it('lists a fault with its step and a Go to step button that selects the step', async () => {
    stubBuilderApi({
      steps: STEPS,
      readiness: {
        ready: false,
        unavailableTypes: [],
        faults: [
          {
            stepOrder: 2,
            stepId: 'b',
            kind: 'INCOMPLETE',
            message: 'reads a step that is not before it',
          },
        ],
      },
    });
    const user = open();

    expect(await screen.findByText('1 thing to fix')).toBeInTheDocument();
    expect(
      screen.getByText('Step 2 Greet: reads a step that is not before it'),
    ).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Go to step' }));

    expect(await screen.findByRole('heading', { name: /^Step 2/ })).toBeInTheDocument();
  });

  it('shows Ready to run and says so when the last fault is fixed by a write', async () => {
    const { state } = stubBuilderApi({
      steps: STEPS,
      readiness: {
        ready: false,
        unavailableTypes: [],
        faults: [{ stepOrder: 3, stepId: 'c', kind: 'INCOMPLETE', message: 'is empty' }],
      },
    });
    const user = open();
    await screen.findByText('1 thing to fix');

    state.readiness = { ready: true, faults: [], unavailableTypes: [] };
    await user.click(await screen.findByRole('button', { name: 'Delete C' }));
    await user.click(
      within(screen.getByRole('dialog', { name: 'Delete this step?' })).getByRole('button', {
        name: 'Delete',
      }),
    );

    await waitFor(() => expect(screen.getAllByText('Ready to run')).toHaveLength(2));
    expect(
      screen
        .getAllByRole('status')
        .some(
          (region) =>
            region.classList.contains('visually-hidden') && region.textContent === 'Ready to run',
        ),
    ).toBe(true);
  });

  it('lists a warning beside Ready to run and opens the step it names', async () => {
    stubBuilderApi({
      steps: STEPS,
      readiness: {
        ready: true,
        unavailableTypes: [],
        faults: [],
        warnings: [{ stepOrder: 2, stepId: 'b', message: 'reads “tone”, which does not exist' }],
      },
    });
    const user = open();

    expect(await screen.findByText('1 thing to check before you run')).toBeInTheDocument();
    expect(screen.getAllByText('Ready to run').length).toBeGreaterThan(0);
    const line = screen.getByText('Step 2 Greet: reads “tone”, which does not exist');
    await user.click(
      within(line.closest('li') as HTMLElement).getByRole('button', { name: 'Go to step' }),
    );

    expect(await screen.findByRole('heading', { name: /^Step 2/ })).toBeInTheDocument();
  });

  it('offers Add step for a whole-workflow fault', async () => {
    stubBuilderApi({
      steps: [],
      readiness: {
        ready: false,
        unavailableTypes: [],
        faults: [{ stepOrder: 0, kind: 'INCOMPLETE', message: 'has no steps' }],
      },
    });
    const user = open();

    expect(await screen.findByText('Workflow: has no steps')).toBeInTheDocument();
    const checklist = screen.getByRole('region', { name: 'Ready to run?' });
    await user.click(within(checklist).getByRole('button', { name: 'Add step' }));

    expect(await screen.findByRole('dialog', { name: 'Add a step' })).toBeVisible();
  });

  it('reads the readiness once more after each write', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await screen.findByText('Ready to run');
    expect(readinessReads(calls)).toBe(1);

    await user.click(await screen.findByRole('button', { name: 'Delete C' }));
    await user.click(
      within(screen.getByRole('dialog', { name: 'Delete this step?' })).getByRole('button', {
        name: 'Delete',
      }),
    );

    await waitFor(() => expect(readinessReads(calls)).toBe(2));
  });

  it('shows an error with Retry when the read fails, and blocks Publish with "Readiness unknown"', async () => {
    let fail = true;
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        fail && call.path === READINESS_PATH ? { status: 500, body: { status: 500 } } : undefined,
    });
    const user = open();

    expect(await screen.findByText('Could not check if the workflow can run')).toBeInTheDocument();
    const publish = screen.getByRole('button', { name: 'Publish' });
    expect(publish).toHaveAttribute('aria-disabled', 'true');
    expect(publish).toHaveAccessibleDescription('Readiness unknown');

    fail = false;
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('Ready to run')).toBeInTheDocument();
    expect(readinessReads(calls)).toBeGreaterThanOrEqual(2);
  });

  it('shows a busy region with the loading text while the read is out', async () => {
    stubBuilderApi({
      steps: STEPS,
      override: (call) => (call.path === READINESS_PATH ? new Promise(() => undefined) : undefined),
    });
    open();

    const label = await screen.findByText('Checking if the workflow can run');
    expect(label.closest('[aria-busy="true"]')).not.toBeNull();
  });
});
