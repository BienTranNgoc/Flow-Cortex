import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '@flow-cortex/api-client';
import type { ParamField, ProblemDetail } from '@flow-cortex/api-client';
import { stubModalDialog } from '../../test/modalDialog';
import { AddStepDialog } from './AddStepDialog';
import { mapRefusal } from './builderErrors';
import { snapshotStepTypes } from './builderTestKit';

const fieldsOf = (type: string): ParamField[] => {
  const found = snapshotStepTypes().find((entry) => entry.type === type);
  if (!found) throw new Error(`${type} is not in the snapshot`);
  return found.schema.fields;
};

const refused = (line: string) =>
  mapRefusal(
    'addStep',
    new ApiError(400, {
      status: 400,
      errors: { 'steps[0].config': line },
    } as unknown as ProblemDetail),
  );

function renderDialog(type: string, extra: Partial<Parameters<typeof AddStepDialog>[0]> = {}) {
  const onConfirm = vi.fn();
  const onCancel = vi.fn();
  render(
    <AddStepDialog
      open
      type={type}
      fields={fieldsOf(type)}
      busy={false}
      refusal={null}
      onConfirm={onConfirm}
      onCancel={onCancel}
      onRetry={() => undefined}
      onReload={() => undefined}
      {...extra}
    />,
  );
  return { onConfirm, onCancel, user: userEvent.setup() };
}

describe('AddStepDialog', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => restoreDialog());

  it('is named after the step type and lists only the required fields', () => {
    renderDialog('connector.call');

    const dialog = screen.getByRole('dialog', { name: 'Add step: Call a connector' });
    expect(within(dialog).getByRole('textbox', { name: 'Connector' })).toBeInTheDocument();
    expect(within(dialog).getByRole('textbox', { name: 'URL' })).toBeInTheDocument();
    expect(within(dialog).queryByRole('combobox', { name: 'Method' })).toBeNull();
    expect(within(dialog).queryByRole('textbox', { name: 'Body' })).toBeNull();
  });

  it('sends nothing when render_video is confirmed with no profile, and marks the profile control', async () => {
    const { onConfirm, user } = renderDialog('render_video');
    const profile = screen.getByRole('combobox', { name: 'Profile' });

    await user.click(screen.getByRole('button', { name: 'Add step' }));

    expect(onConfirm).not.toHaveBeenCalled();
    expect(profile).toHaveAttribute('aria-invalid', 'true');
    const message = screen.getByText('This field is required');
    expect(profile.getAttribute('aria-describedby')).toContain(message.id);
  });

  it('confirms connector.call with exactly the two entered values', async () => {
    const { onConfirm, user } = renderDialog('connector.call');

    await user.type(screen.getByRole('textbox', { name: 'Connector' }), 'crm');
    await user.type(screen.getByRole('textbox', { name: 'URL' }), 'https://api.example.com/x');
    await user.click(screen.getByRole('button', { name: 'Add step' }));

    expect(onConfirm).toHaveBeenCalledTimes(1);
    expect(onConfirm).toHaveBeenCalledWith({
      connector: 'crm',
      url: 'https://api.example.com/x',
    });
  });

  it('checks a nested required field: iterate needs its child type', async () => {
    const { onConfirm, user } = renderDialog('iterate');
    const child = screen.getByRole('group', { name: 'Child' });

    await user.click(screen.getByRole('button', { name: 'Add step' }));
    expect(onConfirm).not.toHaveBeenCalled();
    expect(within(child).getByText('This field is required')).toBeInTheDocument();

    await user.selectOptions(within(child).getByRole('combobox', { name: 'Type' }), 'echo');
    await user.click(screen.getByRole('button', { name: 'Add step' }));
    expect(onConfirm).toHaveBeenCalledWith({ child: { type: 'echo' } });
  });

  it('flags a too-long value locally and does not confirm it', async () => {
    const { onConfirm, user } = renderDialog('connector.call');

    await user.type(screen.getByRole('textbox', { name: 'Connector' }), 'crm');
    await user.click(screen.getByRole('textbox', { name: 'URL' }));
    await user.paste('x'.repeat(2049));
    await user.click(screen.getByRole('button', { name: 'Add step' }));

    expect(onConfirm).not.toHaveBeenCalled();
    expect(screen.getByText('At most 2048 characters')).toBeInTheDocument();
  });

  it('keeps the typed values and shows a server refusal under the field it names', async () => {
    const { user } = renderDialog('connector.call', {
      refusal: refused('url: TOO_LONG (max 2048)'),
    });

    expect(screen.getByText('At most 2048 characters')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'URL' })).toHaveAttribute('aria-invalid', 'true');
    await user.type(screen.getByRole('textbox', { name: 'Connector' }), 'crm');
    expect(screen.getByRole('textbox', { name: 'Connector' })).toHaveValue('crm');
    expect(document.body.textContent).not.toMatch(/TOO_LONG/);
  });

  it('shows a refusal that names no field of the dialog as one sentence', () => {
    renderDialog('connector.call', { refusal: refused('headers: TOO_MANY (max 10)') });

    expect(screen.getByText(/Headers: At most 10 items/)).toBeInTheDocument();
  });

  it('cancels with the Cancel button', async () => {
    const { onCancel, user } = renderDialog('connector.call');

    await user.click(screen.getByRole('button', { name: 'Cancel' }));

    expect(onCancel).toHaveBeenCalledTimes(1);
  });

  it('disables Add step while the add is in flight', () => {
    renderDialog('connector.call', { busy: true });

    expect(screen.getByRole('button', { name: 'Add step' })).toHaveAttribute(
      'aria-disabled',
      'true',
    );
  });
});
