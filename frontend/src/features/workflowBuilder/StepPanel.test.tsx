import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubBuilderApi, writes } from './builderTestKit';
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
