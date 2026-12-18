import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { AUTOSAVE_DELAY_MS } from './useAutosave';
import { problem, snapshotStepTypes, stubBuilderApi, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [
  { id: 'a', type: 'echo', name: 'Say hi' },
  {
    id: 'b',
    type: 'echo',
    name: 'Say hi again',
    inputRef: '{step:1}',
    config: { profile: 'fast' },
  },
];

async function openPanel(stepName = 'Say hi again') {
  renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
  const user = userEvent.setup();
  await user.click(await screen.findByRole('button', { name: `Edit ${stepName}` }));
  return user;
}

const nameField = () => screen.getByRole('textbox', { name: 'Name' });
const refField = () => screen.getByRole('combobox', { name: 'Input reference' });
const configField = () => screen.getByRole('textbox', { name: 'Settings (JSON)' });
const save = () => screen.getByRole('button', { name: 'Save now' });
const setConfig = (value: string) => fireEvent.change(configField(), { target: { value } });

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('StepPanel', () => {
  it('sends only the name when only the name changed', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = await openPanel();

    await user.clear(nameField());
    await user.type(nameField(), 'Greet');
    await user.click(save());

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]).toMatchObject({
      method: 'PATCH',
      path: '/api/v1/workflows/w1/steps/b',
      body: { name: 'Greet' },
    });
  });

  it('sends an empty string for a field the owner cleared', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = await openPanel();

    await user.clear(refField());
    await user.click(save());

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({ inputRef: '' });
  });

  it('sends nothing when nothing changed', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = await openPanel();

    expect(configField()).toHaveValue(JSON.stringify({ profile: 'fast' }, null, 2));
    await user.click(save());

    expect(writes(calls)).toHaveLength(0);
  });

  it('never puts a type or an order in the body', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = await openPanel();

    // Changes without focus moves, so only the Save now press sends.
    fireEvent.change(nameField(), { target: { value: 'Greet' } });
    fireEvent.change(refField(), { target: { value: '@x' } });
    setConfig('{"profile":"slow"}');
    await user.click(save());

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    const keys = Object.keys(writes(calls)[0]?.body as object).sort();
    expect(keys).toEqual(['config', 'inputRef', 'name']);
  });

  it('sends a valid settings object as an object', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = await openPanel();

    setConfig('{"profile":"standard"}');
    await user.click(save());

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({ config: { profile: 'standard' } });
  });

  it('blocks Save on text that is not JSON and keeps the text', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = await openPanel();

    setConfig('{"profile":');

    expect(configField()).toHaveAttribute('aria-invalid', 'true');
    const message = screen.getByText('Not valid JSON');
    expect(configField().getAttribute('aria-describedby')).toBe(message.id);
    expect(save()).toBeDisabled();
    expect(configField()).toHaveValue('{"profile":');
    await user.click(save());
    expect(writes(calls)).toHaveLength(0);
  });

  it('refuses an array as settings', async () => {
    stubBuilderApi({ steps: STEPS });
    await openPanel();

    setConfig('[1,2]');

    expect(screen.getByText('The settings must be a JSON object.')).toBeInTheDocument();
    expect(save()).toBeDisabled();
  });

  it('refuses settings of 50,001 characters and accepts exactly 50,000', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = await openPanel();
    // `{"k":"` and `"}` take 8 characters around the value.
    const withLength = (total: number) => `{"k":"${'x'.repeat(total - 8)}"}`;

    setConfig(withLength(50_001));
    expect(
      screen.getByText('The settings can have at most 50,000 characters.'),
    ).toBeInTheDocument();
    expect(save()).toBeDisabled();

    setConfig(withLength(50_000));
    expect(save()).toBeEnabled();
    await user.click(save());
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
  });
});

describe('StepPanel settings form', () => {
  const LLM = { id: 'l', type: 'llm.text', name: 'Write' };
  const field = (name: string) => screen.getByRole('textbox', { name });

  it('shows the generated form with no JSON outside the collapsed Advanced section', async () => {
    stubBuilderApi({ steps: [LLM] });
    await openPanel('Write');

    expect(field('Prompt')).toBeInTheDocument();
    expect(field('Temperature')).toBeInTheDocument();
    const advanced = screen.getByText('Advanced').closest('details');
    expect(advanced).not.toHaveAttribute('open');
    expect(configField().closest('details')).toBe(advanced);
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('sends nothing while maxOutputTokens is 9000, then one request once it is 2000', async () => {
    const { calls } = stubBuilderApi({ steps: [LLM] });
    const user = await openPanel('Write');
    const tokens = field('Max output tokens');

    await user.clear(tokens);
    await user.type(tokens, '9000');
    await user.tab();

    expect(screen.getByText('Must be between 1 and 8192')).toBeInTheDocument();
    expect(screen.getByText('Not saved: fix the highlighted field')).toBeInTheDocument();
    expect(save()).toBeDisabled();
    expect(writes(calls)).toHaveLength(0);

    // Fixing the value is saved by autosave alone: Save now is never pressed, and the typing stays
    // in the field, so no blur flushes it early.
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      await user.clear(tokens);
      await user.type(tokens, '2000');
      expect(writes(calls)).toHaveLength(0);

      await act(async () => {
        await vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS + 100);
      });
      await waitFor(() => expect(writes(calls)).toHaveLength(1));
    } finally {
      vi.useRealTimers();
    }
    expect(writes(calls)[0]?.body).toEqual({ config: { maxOutputTokens: 2000 } });
    expect(screen.queryByText('Must be between 1 and 8192')).toBeNull();
  });

  const sentConfigs = (calls: Parameters<typeof writes>[0]) =>
    writes(calls).filter((call) => (call.body as { config?: unknown } | undefined)?.config);

  it('never sends an out-of-range value typed in Advanced JSON', async () => {
    const { calls } = stubBuilderApi({ steps: [LLM] });
    await openPanel('Write');

    setConfig('{"maxOutputTokens": 9000}');
    expect(await screen.findByText('Must be between 1 and 8192')).toBeInTheDocument();
    await new Promise((resolve) => setTimeout(resolve, 2500));

    expect(writes(calls)).toHaveLength(0);
    expect(save()).toBeDisabled();
  }, 10000);

  it('never sends a kept invalid draft once the panel is opened again', async () => {
    const { calls } = stubBuilderApi({
      steps: [LLM, { id: 'e', type: 'echo', name: 'Other' }],
    });
    const user = await openPanel('Write');
    const tokens = field('Max output tokens');

    await user.clear(tokens);
    await user.type(tokens, '9000');
    await user.tab();
    await user.click(screen.getByRole('button', { name: 'Edit Other' }));
    await user.click(await screen.findByRole('button', { name: 'Edit Write' }));
    await new Promise((resolve) => setTimeout(resolve, 2500));

    expect(sentConfigs(calls)).toHaveLength(0);
    expect(screen.getByText('Must be between 1 and 8192')).toBeInTheDocument();
    expect(save()).toBeDisabled();
  }, 15000);

  it('sends no config when a name edit is made on a step that was stored invalid', async () => {
    const { calls } = stubBuilderApi({
      steps: [{ ...LLM, config: { maxOutputTokens: 9000 } }],
    });
    const user = await openPanel('Write');

    await user.type(nameField(), '!');
    await user.click(save());

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({ name: 'Write!' });
    expect(sentConfigs(calls)).toHaveLength(0);
  });

  it('saves a typed prompt as the only key: defaults are shown, not written', async () => {
    const { calls } = stubBuilderApi({ steps: [LLM] });
    const user = await openPanel('Write');

    expect(field('Temperature')).toHaveValue('0.7');
    await user.type(field('Prompt'), 'Hi');
    await user.click(save());

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({ config: { prompt: 'Hi' } });
  });

  it('keeps a legacy key and an outputInputs list on save, and hides the list from the form', async () => {
    const outputInputs = [{ stepOrder: 1, outputName: 'video.mp4', inputKey: 'video' }];
    const { calls } = stubBuilderApi({
      steps: [
        { id: 'a', type: 'ingest_video', name: 'Upload' },
        {
          id: 'r',
          type: 'render_video',
          name: 'Render',
          config: { profile: 'draft', voice_speed: 1.3, outputInputs },
        },
      ],
    });
    const user = await openPanel('Render');

    expect(screen.getByText('voice_speed')).toBeInTheDocument();
    expect(screen.queryByText('outputInputs')).toBeNull();
    await user.selectOptions(screen.getByRole('combobox', { name: 'Mode' }), 'plan');
    await user.click(save());

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({
      config: { profile: 'draft', voice_speed: 1.3, outputInputs, mode: 'plan' },
    });
  });

  it('autosaves a valid edit after the delay with the existing timer', async () => {
    const { calls } = stubBuilderApi({ steps: [LLM] });
    const user = await openPanel('Write');

    await user.type(field('Prompt'), 'Hi');
    expect(writes(calls)).toHaveLength(0);

    await waitFor(() => expect(writes(calls)).toHaveLength(1), { timeout: 4000 });
    expect(writes(calls)[0]?.body).toEqual({ config: { prompt: 'Hi' } });
  });

  it('puts a valid JSON edit in Advanced back into the form', async () => {
    stubBuilderApi({ steps: [LLM] });
    await openPanel('Write');

    setConfig('{"prompt":"From JSON","temperature":1.5}');

    expect(field('Prompt')).toHaveValue('From JSON');
    expect(field('Temperature')).toHaveValue('1.5');
  });

  it('shows a server range refusal under the field, translated, without the server line', async () => {
    stubBuilderApi({
      steps: [LLM],
      override: (call) =>
        call.method === 'PATCH'
          ? problem(400, { errors: { 'steps[0].config': 'temperature: OUT_OF_RANGE 0..2' } })
          : undefined,
    });
    const user = await openPanel('Write');

    await user.clear(field('Temperature'));
    await user.type(field('Temperature'), '1');
    await user.click(save());

    const message = await screen.findByText('Must be between 0 and 2');
    expect(field('Temperature')).toHaveAttribute('aria-invalid', 'true');
    expect(field('Temperature').getAttribute('aria-describedby')).toContain(message.id);
    expect(document.body.textContent).not.toMatch(/OUT_OF_RANGE/);
    expect(screen.getAllByText('Must be between 0 and 2')).toHaveLength(1);
  });

  it('shows a refusal of a field the form does not draw as one sentence above the form', async () => {
    stubBuilderApi({
      steps: [LLM],
      override: (call) =>
        call.method === 'PATCH'
          ? problem(400, { errors: { 'steps[0].config': 'prompt: NEW_RULE x' } })
          : undefined,
    });
    const user = await openPanel('Write');

    await user.type(field('Prompt'), 'Hi');
    await user.click(save());

    expect(await screen.findByText('The value of Prompt is not accepted')).toBeInTheDocument();
    expect(document.body.textContent).not.toMatch(/NEW_RULE/);
  });

  it('falls back to the JSON editor with a banner when the step types cannot be read, and Retry renders the form', async () => {
    const api = stubBuilderApi({ steps: [LLM], stepTypes: 'error' });
    const user = await openPanel('Write');

    expect(configField()).toHaveValue('');
    const banner = screen.getByRole('alert');
    expect(banner).toHaveTextContent('The settings form could not be loaded');
    expect(screen.queryByRole('textbox', { name: 'Prompt' })).toBeNull();

    api.state.stepTypes = snapshotStepTypes();
    await user.click(within(banner).getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('textbox', { name: 'Prompt' })).toBeInTheDocument();
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('shows a skeleton while the step types are being read', async () => {
    stubBuilderApi({ steps: [LLM], stepTypes: 'pending' });
    await openPanel('Write');

    expect(screen.getByText('Loading the settings form')).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: 'Prompt' })).toBeNull();
  });

  it('keeps the JSON editor as the main view for a type the server does not declare', async () => {
    stubBuilderApi({
      steps: [{ id: 'x', type: 'echo', name: 'Say hi', config: { profile: 'fast' } }],
      stepTypes: snapshotStepTypes().map((entry) =>
        entry.type === 'echo' ? { ...entry, schema: { ...entry.schema, declared: false } } : entry,
      ),
    });
    await openPanel('Say hi');

    expect(configField()).toHaveValue(JSON.stringify({ profile: 'fast' }, null, 2));
    expect(screen.getByText('Advanced').closest('details')).toHaveAttribute('open');
    expect(screen.queryByRole('alert')).toBeNull();
  });
});
