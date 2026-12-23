import type { WorkflowInputField } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { InputFieldPicker } from './InputFieldPicker';
import { InputFormDialog } from './InputFormDialog';
import { keyFromLabel } from './inputFormDraft';

const SAVE = 'PUT /api/v1/workflows/w1/input-form';
const TOPIC: WorkflowInputField = { key: 'topic', label: 'Topic', type: 'short_text', required: true };

function renderDialog(fields: WorkflowInputField[], extra: Record<string, Handler> = {}) {
  const calls = stubApi({ [SAVE]: { status: 200, body: { id: 'w1' } }, ...extra });
  renderRoute(
    '/',
    '/',
    <InputFormDialog workflowId="w1" fields={fields} enqueue={(write) => write()} />,
  );
  return calls;
}

const saved = (calls: ReturnType<typeof stubApi>) =>
  calls.filter((call) => call.method === 'PUT').map((call) => call.body);

describe('InputFormDialog', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
  });
  afterEach(() => {
    restore();
    vi.unstubAllGlobals();
  });

  it('adds a field whose key follows its name and saves it', async () => {
    const calls = renderDialog([]);
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Input form' }));
    await user.click(screen.getByRole('button', { name: 'Add field' }));

    const field = screen.getByRole('group', { name: 'Field 1' });
    await waitFor(() => expect(within(field).getByLabelText('Name')).toHaveFocus());
    await user.type(within(field).getByLabelText('Name'), 'Chủ đề');
    expect(within(field).getByLabelText('Key')).toHaveValue('chu_de');
    expect(within(field).getByText('A step reads it as {input:chu_de}')).toBeInTheDocument();
    await user.click(within(field).getByLabelText('An answer is required'));
    await user.click(screen.getByRole('button', { name: 'Save form' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(saved(calls)).toEqual([
      { fields: [{ key: 'chu_de', label: 'Chủ đề', type: 'short_text', required: true }] },
    ]);
  });

  it('removes the form when the last field is removed', async () => {
    const calls = renderDialog([TOPIC]);
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Input form (1 field)' }));
    await user.click(screen.getByRole('button', { name: 'Remove field 1' }));
    await user.click(screen.getByRole('button', { name: 'Save form' }));

    await waitFor(() => expect(saved(calls)).toEqual([{ fields: [] }]));
  });

  it('shows a refusal at the field the server names and keeps the dialog open', async () => {
    renderDialog([TOPIC], {
      [SAVE]: {
        status: 422,
        body: {
          status: 422,
          code: 'INPUT_FORM_DEFINITION_INVALID',
          errors: { 'fields[0].key': 'This key is not valid.' },
        },
      },
    });
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Input form (1 field)' }));
    await user.click(screen.getByRole('button', { name: 'Save form' }));

    expect(await screen.findByText('This key is not valid.')).toBeInTheDocument();
    expect(screen.getByLabelText('Key')).toHaveAccessibleDescription(/This key is not valid\./);
    expect(screen.getByRole('dialog')).toBeInTheDocument();
  });
});

describe('InputFieldPicker', () => {
  it('writes the reference of the chosen field and leaves files out', async () => {
    const onChange = vi.fn();
    renderRoute(
      '/',
      '/',
      <InputFieldPicker
        fields={[TOPIC, { key: 'photo', label: 'Photo', type: 'file', required: false }]}
        inputRef=""
        disabled={false}
        onChange={onChange}
      />,
    );
    expect(screen.queryByRole('option', { name: 'Photo' })).not.toBeInTheDocument();
    await userEvent
      .setup()
      .selectOptions(screen.getByLabelText('Read one answer of the input form'), 'Topic');
    expect(onChange).toHaveBeenCalledWith('{input:topic}');
  });
});

describe('keyFromLabel', () => {
  it('numbers a key that is taken and gives none for a name without letters', () => {
    expect(keyFromLabel('Topic', ['topic'])).toBe('topic_2');
    expect(keyFromLabel('123', [])).toBe('');
  });
});
