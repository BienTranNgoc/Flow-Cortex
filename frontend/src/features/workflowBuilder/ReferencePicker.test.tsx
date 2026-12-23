import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubBuilderApi, writes, type StepSeed } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS: StepSeed[] = [
  { id: 'a', name: 'Name1' },
  { id: 'b', name: 'Name2' },
  { id: 'c', name: 'Name3' },
];

async function openPanel(stepName: string) {
  renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
  const user = userEvent.setup();
  await user.click(await screen.findByRole('button', { name: `Edit ${stepName}` }));
  return user;
}

const field = () => screen.getByRole('combobox', { name: 'Input reference' });

afterEach(async () => {
  // A closing panel sends its text on unmount; let that write answer while the stub is still there,
  // or its failure would be kept as a draft that the next test's page restores.
  cleanup();
  await new Promise((resolve) => setTimeout(resolve, 0));
  vi.unstubAllGlobals();
});

describe('ReferencePicker', () => {
  it('writes the chosen step with the caret before the closing brace', async () => {
    stubBuilderApi({ steps: STEPS });
    const user = await openPanel('Name3');

    await user.type(field(), '@');
    await user.keyboard('{ArrowDown}{Enter}');

    const input = field() as HTMLInputElement;
    expect(input).toHaveValue('{step:Name2}');
    expect(input.selectionStart).toBe('{step:Name2}'.length - 1);
    expect(screen.queryByRole('listbox')).toBeNull();
  });

  it('picks the option that is clicked with the mouse', async () => {
    stubBuilderApi({ steps: STEPS });
    const user = await openPanel('Name3');

    await user.type(field(), '@');
    const options = screen.getAllByRole('option');
    await user.click(options[1] as HTMLElement);

    expect(field()).toHaveValue('{step:Name1}');
    expect(screen.queryByRole('listbox')).toBeNull();
  });

  it('picks nothing when the click lands on the list and not on an option', async () => {
    stubBuilderApi({ steps: STEPS });
    const user = await openPanel('Name3');

    await user.type(field(), '@');
    fireEvent.mouseDown(screen.getByRole('listbox'));

    expect(field()).toHaveValue('@');
    expect(screen.getByRole('listbox')).toBeVisible();
  });

  it('says there is nothing to read from at the first step', async () => {
    stubBuilderApi({ steps: STEPS });
    const user = await openPanel('Name1');

    await user.type(field(), '@');

    expect(screen.getByText('No earlier step to read from')).toBeVisible();
    expect(screen.queryByRole('option')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Reads from' })).toBeNull();
  });

  it('offers the data store keys after the steps and writes the whole reference', async () => {
    stubBuilderApi({ steps: STEPS, dataKeys: ['tone', 'brand.name'] });
    const user = await openPanel('Name2');
    await screen.findByRole('button', { name: 'Reads from' });

    await user.type(field(), '@');
    await waitFor(() =>
      expect(screen.getAllByRole('option').map((option) => option.textContent)).toEqual([
        'Step 1: Name1 (Echo)',
        'Data store: brand.name',
        'Data store: tone',
      ]),
    );
    await user.type(field(), 'ton');
    await user.keyboard('{ArrowDown}{Enter}');

    const input = field() as HTMLInputElement;
    expect(input).toHaveValue('{data:tone}');
    expect(input.selectionStart).toBe('{data:tone}'.length);
  });

  it('lets the first step read the data store too', async () => {
    stubBuilderApi({ steps: STEPS, dataKeys: ['tone'] });
    const user = await openPanel('Name1');

    await user.click(await screen.findByRole('button', { name: 'Reads from' }));

    expect(screen.getByRole('option', { name: 'Data store: tone' })).toBeVisible();
  });

  it('offers steps, data store keys and form answers together and leaves file fields out', async () => {
    stubBuilderApi({
      steps: STEPS,
      dataKeys: ['tone'],
      inputFields: [
        { key: 'topic', label: 'Main topic', type: 'short_text', required: true },
        { key: 'photo', label: 'Photo', type: 'file', required: false },
      ],
    });
    const user = await openPanel('Name2');

    await user.type(field(), '@');
    await waitFor(() =>
      expect(screen.getAllByRole('option', { name: /: / }).map((o) => o.textContent)).toEqual([
        'Step 1: Name1 (Echo)',
        'Data store: tone',
        'Input form: Main topic',
      ]),
    );
    await user.type(field(), 'main');
    await user.keyboard('{ArrowDown}{Enter}');

    const input = field() as HTMLInputElement;
    expect(input).toHaveValue('{input:topic}');
    expect(input.selectionStart).toBe('{input:topic}'.length);
  });

  it('lets the first step choose a form answer', async () => {
    stubBuilderApi({
      steps: STEPS,
      inputFields: [{ key: 'topic', label: 'Main topic', type: 'short_text', required: true }],
    });
    const user = await openPanel('Name1');

    await user.click(await screen.findByRole('button', { name: 'Reads from' }));

    expect(screen.getByRole('option', { name: 'Input form: Main topic' })).toBeVisible();
  });

  it('closes on Escape and keeps the at-sign and the focus', async () => {
    stubBuilderApi({ steps: STEPS });
    const user = await openPanel('Name3');

    await user.type(field(), '@');
    expect(screen.getByRole('listbox')).toBeVisible();
    await user.keyboard('{Escape}');

    expect(screen.queryByRole('listbox')).toBeNull();
    expect(field()).toHaveValue('@');
    expect(field()).toHaveFocus();
  });

  it('filters by the text after the at-sign and announces the count', async () => {
    stubBuilderApi({
      steps: [
        { id: 'a', name: 'Script' },
        { id: 'b', name: 'Voice' },
        { id: 'c', name: 'Clip' },
        { id: 'd' },
      ],
    });
    const user = await openPanel('Echo');

    await user.type(field(), '@vo');

    const options = screen.getAllByRole('option');
    expect(options).toHaveLength(1);
    expect(options[0]).toHaveTextContent('Voice');
    expect(screen.getByText('1 result')).toBeInTheDocument();
  });

  it('shows no match and writes nothing on Enter', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = await openPanel('Name3');

    await user.type(field(), '@zzz');
    expect(screen.getAllByText('No step matches').length).toBeGreaterThan(0);
    await user.keyboard('{Enter}');

    expect(field()).toHaveValue('@zzz');
    expect(writes(calls)).toHaveLength(0);
  });

  it('wires the combobox roles to the highlighted option', async () => {
    stubBuilderApi({ steps: STEPS });
    const user = await openPanel('Name3');

    expect(field()).toHaveAttribute('aria-expanded', 'false');
    await user.type(field(), '@');
    await user.keyboard('{ArrowDown}');

    const list = screen.getByRole('listbox');
    expect(field()).toHaveAttribute('aria-expanded', 'true');
    expect(field()).toHaveAttribute('aria-controls', list.id);
    const [first] = within(list).getAllByRole('option');
    expect(first).toHaveAttribute('aria-selected', 'true');
    expect(field()).toHaveAttribute('aria-activedescendant', first?.id);
  });

  it('writes the order for a step whose name is digits only', async () => {
    stubBuilderApi({
      steps: [
        { id: 'a', name: 'Name1' },
        { id: 'b', name: '1' },
        { id: 'c', name: 'Name3' },
      ],
    });
    const user = await openPanel('Name3');

    await user.type(field(), '@');
    await user.keyboard('{ArrowDown}{Enter}');

    // `{step:1}` would point at step 1 (StepReferences.parse reads digits as an order).
    expect(field()).toHaveValue('{step:2}');
  });

  it('opens nothing for a path typed after a chosen step', async () => {
    stubBuilderApi({ steps: STEPS });
    const user = await openPanel('Name3');

    await user.type(field(), '@');
    await user.keyboard('{ArrowDown}{Enter}');
    await user.keyboard('.url');

    expect(screen.queryByRole('listbox')).toBeNull();
    expect(field()).toHaveValue('{step:Name2.url}');
  });
});
