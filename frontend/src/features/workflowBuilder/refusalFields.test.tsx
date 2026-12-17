import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, type RecordedCall } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { problem, stubBuilderApi } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [
  { id: 'a', type: 'fetch_video', name: 'A' },
  { id: 'b', type: 'echo', name: 'B' },
];

function open() {
  renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
  return userEvent.setup();
}

const refuseAdd = (body: Record<string, unknown>) => (call: RecordedCall) =>
  call.method === 'POST' && call.path.endsWith('/steps') ? problem(400, body) : undefined;

async function addEcho(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: 'Add step' }));
  const palette = screen.getByRole('dialog', { name: 'Add a step' });
  await user.click(within(palette).getByRole('button', { name: 'Echo' }));
  return palette;
}

describe('field refusals of step writes', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it('shows an unknown type above the palette list with the server line second', async () => {
    stubBuilderApi({
      steps: STEPS,
      override: refuseAdd({ errors: { 'steps[2].type': "unknown capability 'x'; allowed: echo" } }),
    });
    const user = open();
    const palette = await addEcho(user);

    const alert = await within(palette).findByRole('alert');
    expect(alert.firstChild?.textContent).toBe('This step type cannot be added at this position.');
    expect(alert.lastChild?.textContent).toBe("unknown capability 'x'; allowed: echo");
    const list = within(palette).getAllByRole('list')[0] as HTMLElement;
    expect(alert.compareDocumentPosition(list) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('shows a 422 on config under the config field and keeps the typed text', async () => {
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        call.method === 'PATCH' && call.path.endsWith('/steps/b')
          ? problem(422, { errors: { config: 'must be an object' } })
          : undefined,
    });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Edit B' }));
    const config = screen.getByRole('textbox', { name: 'Settings (JSON)' });
    fireEvent.change(config, { target: { value: '{"profile":"fast"}' } });
    await user.click(screen.getByRole('button', { name: 'Save now' }));

    await waitFor(() =>
      expect(config).toHaveAccessibleDescription(
        'Settings must be a JSON object of at most 50,000 characters. must be an object',
      ),
    );
    expect(config).toHaveValue('{"profile":"fast"}');
    expect(config).toHaveAttribute('aria-invalid', 'true');
    expect(calls.filter((call) => call.method === 'PATCH')).toHaveLength(1);
  });

  it('maps a refused first step on delete to the step that would become step 1', async () => {
    stubBuilderApi({
      steps: [STEPS[1] as (typeof STEPS)[number], STEPS[0] as (typeof STEPS)[number]],
      override: (call) =>
        call.method === 'DELETE'
          ? problem(400, { errors: { 'steps[0].type': 'cannot be the first step' } })
          : undefined,
    });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Delete B' }));
    const dialog = screen.getByRole('dialog', { name: 'Delete this step?' });
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }));

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      'The step that would become step 1 cannot start this workflow.',
    );
    expect(dialog).toHaveAttribute('open');
  });

  it('shows the step limit when the 32,768th step is refused', async () => {
    stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        call.method === 'POST' && call.path.endsWith('/steps')
          ? problem(422, { detail: 'Too many steps' })
          : undefined,
    });
    const user = open();
    const palette = await addEcho(user);

    expect(await within(palette).findByRole('alert')).toHaveTextContent(
      'A workflow can hold at most 32,767 steps.',
    );
  });

  it('shows the position text with the highest position', async () => {
    stubBuilderApi({
      steps: STEPS,
      override: refuseAdd({ errors: { position: 'must be between 1 and 3' } }),
    });
    const user = open();
    const palette = await addEcho(user);

    expect(await within(palette).findByRole('alert')).toHaveTextContent(
      'Choose a position from 1 to 3.',
    );
  });
});
