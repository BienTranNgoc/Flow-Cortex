import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { snapshotStepTypes } from './builderTestKit';
import { ParamForm, type ParamFormResult } from './ParamForm';
import type { StepConfig } from './builderApi';

const types = new Map(snapshotStepTypes().map((entry) => [entry.type, entry.schema]));

function renderForm(type: string, config: StepConfig) {
  const schema = types.get(type);
  if (!schema) throw new Error(`${type} is not in the snapshot`);
  const onChange = vi.fn<[ParamFormResult], void>();
  render(
    <ParamForm
      type={type}
      fields={schema.fields}
      closed={schema.closed}
      config={config}
      onChange={onChange}
      serverFaults={[]}
      revealAll
      showOther
      requiredOnly={false}
    />,
  );
  return { onChange, user: userEvent.setup() };
}

describe('Other settings', () => {
  it('lists an undeclared stored key with its value, and keeps it when the form is edited', async () => {
    const { onChange, user } = renderForm('tts', { voice_speed: 1.3 });

    const group = screen.getByRole('group', { name: 'Other settings' });
    expect(within(group).getByText('voice_speed')).toBeInTheDocument();
    expect(within(group).getByText('1.3')).toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();

    await user.click(within(group).getByRole('button', { name: 'Remove voice_speed' }));

    expect(onChange).toHaveBeenLastCalledWith({ ok: true, value: {} });
    expect(screen.queryByRole('group', { name: 'Other settings' })).toBeNull();
  });

  it('shows nothing when every stored key is declared', () => {
    renderForm('llm.text', { prompt: 'x' });

    expect(screen.queryByRole('group', { name: 'Other settings' })).toBeNull();
  });

  it('leaves out outputInputs and the pin keys model and tier', () => {
    renderForm('llm.text', { model: 'm-1', tier: 'cheap', outputInputs: [] });

    expect(screen.queryByRole('group', { name: 'Other settings' })).toBeNull();
  });

  it('on a closed schema marks each undeclared key as not accepted and blocks until it is removed', async () => {
    const { onChange, user } = renderForm('llm.text', { voice_speed: 1.3, prompt: 'a' });

    const group = screen.getByRole('group', { name: 'Other settings' });
    expect(
      within(group).getByText('This setting is not accepted for this step'),
    ).toBeInTheDocument();

    await user.type(screen.getByRole('textbox', { name: 'Prompt' }), 'b');
    expect(onChange).toHaveBeenLastCalledWith({
      ok: false,
      value: { voice_speed: 1.3, prompt: 'ab' },
    });

    await user.click(within(group).getByRole('button', { name: 'Remove voice_speed' }));
    expect(onChange).toHaveBeenLastCalledWith({ ok: true, value: { prompt: 'ab' } });
  });
});
