import type { WorkflowInputField } from '@flow-cortex/api-client';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, stubApi, type Handler } from '../../../test/fakeApi';
import { FieldsStartForm } from './FieldsStartForm';

const START = 'POST /api/v1/workflows/w1/runs';

const FIELDS: WorkflowInputField[] = [
  { key: 'topic', label: 'Topic', type: 'short_text', required: true, help: 'What it is about' },
  { key: 'length', label: 'Length', type: 'number', required: false, defaultValue: '300' },
  { key: 'tone', label: 'Tone', type: 'choice', required: false, options: ['Warm', 'Formal'] },
];

function renderForm(extra: Record<string, Handler> = {}) {
  const calls = stubApi({ [START]: { status: 200, body: { id: 'r1' } }, ...extra });
  renderRoute(
    '/',
    '/',
    <FieldsStartForm
      workflowId="w1"
      fields={FIELDS}
      fileMode="media"
      disabled={false}
      onIncomplete={() => {}}
    />,
    <Route path="/workflows/:id/runs/:runId" element={<p>run page</p>} />,
  );
  return calls;
}

describe('FieldsStartForm', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('sends every answer by key, a default included, and opens the run', async () => {
    const calls = renderForm();
    const user = userEvent.setup();

    expect(screen.getByLabelText('Topic')).toHaveAccessibleDescription('What it is about');
    await user.type(screen.getByLabelText('Topic'), 'Tea');
    await user.selectOptions(screen.getByLabelText(/^Tone/), 'Warm');
    await user.click(screen.getByRole('button'));

    expect(await screen.findByText('run page')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({
      values: { topic: 'Tea', length: '300', tone: 'Warm' },
    });
  });

  it('sends nothing while a required answer is missing and moves focus to it', async () => {
    const calls = renderForm();
    const user = userEvent.setup();

    await user.click(screen.getByRole('button'));

    expect(await screen.findByText('Answer this field.')).toBeInTheDocument();
    expect(screen.getByLabelText('Topic')).toHaveFocus();
    expect(calls.filter((call) => call.method === 'POST')).toHaveLength(0);
  });

  it('shows each refused answer at its own field', async () => {
    renderForm({
      [START]: {
        status: 422,
        body: {
          status: 422,
          code: 'INPUT_FORM_INVALID',
          errors: { 'values.length': 'Enter a number.', 'values.tone': 'Pick an option.' },
        },
      },
    });
    const user = userEvent.setup();
    await user.type(screen.getByLabelText('Topic'), 'Tea');
    await user.click(screen.getByRole('button'));

    expect(await screen.findByText('Enter a number.')).toBeInTheDocument();
    expect(screen.getByLabelText(/^Length/)).toHaveAccessibleDescription('Enter a number.');
    expect(screen.getByLabelText(/^Tone/)).toHaveAccessibleDescription('Pick an option.');
    expect(screen.getByLabelText('Topic')).toHaveValue('Tea');
  });

  it('says the owner changed the form when the server read other fields', async () => {
    renderForm({
      [START]: {
        status: 422,
        body: {
          status: 422,
          code: 'INPUT_FORM_INVALID',
          errors: { 'values.audience': 'Answer this field.' },
        },
      },
    });
    const user = userEvent.setup();
    await user.type(screen.getByLabelText('Topic'), 'Tea');
    await user.click(screen.getByRole('button'));

    expect(await screen.findByRole('alert')).toHaveTextContent('The owner changed this form.');
  });
});
