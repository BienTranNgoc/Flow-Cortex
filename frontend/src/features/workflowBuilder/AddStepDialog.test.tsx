import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '@flow-cortex/api-client';
import type { ParamField, ProblemDetail, StepFiles } from '@flow-cortex/api-client';
import { stubModalDialog } from '../../test/modalDialog';
import { AddStepDialog } from './AddStepDialog';
import { mapRefusal } from './builderErrors';
import { snapshotStepTypes } from './builderTestKit';
import { portsSnapshot } from './stepParamSnapshot';

const fieldsOf = (type: string): ParamField[] => {
  const found = snapshotStepTypes().find((entry) => entry.type === type);
  if (!found) throw new Error(`${type} is not in the snapshot`);
  return found.schema.fields;
};

const filesOf = (type: string | undefined): StepFiles | undefined =>
  type === undefined ? undefined : portsSnapshot.types[type];

const refusedAt = (index: number, line: string) =>
  mapRefusal(
    'addStep',
    new ApiError(400, {
      status: 400,
      errors: { [`steps[${index}].config`]: line },
    } as unknown as ProblemDetail),
  );
const refused = (line: string) => refusedAt(0, line);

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
      order={1}
      steps={[]}
      files={portsSnapshot.types[type]}
      filesOf={filesOf}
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
    const { onConfirm, user } = renderDialog('render_video', {
      steps: [{ order: 1, type: 'fetch_video', name: 'Fetch' }],
    });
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

  it('keeps a refusal about another step off its own field and names that step above the form', () => {
    // The new step is step 1; the refusal is about step 3's profile.
    renderDialog('render_video', { refusal: refusedAt(2, 'profile: REQUIRED') });

    expect(screen.getByRole('combobox', { name: 'Profile' })).not.toHaveAttribute('aria-invalid');
    const line = screen.getByRole('alert');
    expect(line).toHaveTextContent('Step 3: Profile: This field is required');
    expect(line.compareDocumentPosition(screen.getByRole('combobox', { name: 'Profile' }))).toBe(
      Node.DOCUMENT_POSITION_FOLLOWING,
    );
  });

  it('still shows a refusal of its own step under its own field', () => {
    renderDialog('render_video', { order: 3, refusal: refusedAt(2, 'profile: REQUIRED') });

    expect(screen.getByRole('combobox', { name: 'Profile' })).toHaveAttribute(
      'aria-invalid',
      'true',
    );
  });

  it('shows the file-reference section for a file-reading op that has no required field', () => {
    renderDialog('flip', { steps: [{ order: 1, type: 'fetch_video', name: 'Fetch' }] });

    expect(screen.getByRole('group', { name: 'Files from earlier steps' })).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: /Video.*required/ })).toHaveValue('1:video');
  });

  it('confirms with the chosen references merged into the config', async () => {
    const { onConfirm, user } = renderDialog('flip', {
      steps: [{ order: 1, type: 'fetch_video', name: 'Fetch' }],
    });

    await user.click(screen.getByRole('button', { name: 'Add step' }));

    expect(onConfirm).toHaveBeenCalledWith({
      outputInputs: [{ stepOrder: 1, outputName: 'video', inputKey: 'video', optional: false }],
    });
  });

  it('sends nothing and focuses the empty required select when several sources fit', async () => {
    const { onConfirm, user } = renderDialog('flip', {
      steps: [
        { order: 1, type: 'fetch_video', name: 'A' },
        { order: 2, type: 'fetch_video', name: 'B' },
      ],
    });
    const select = screen.getByRole('combobox', { name: /Video/ });
    expect(screen.queryByText("Choose a file for 'Video'")).toBeNull();

    await user.click(screen.getByRole('button', { name: 'Add step' }));

    expect(onConfirm).not.toHaveBeenCalled();
    expect(select).toHaveAttribute('aria-invalid', 'true');
    await waitFor(() => expect(select).toHaveFocus());
    expect(screen.getByText("Choose a file for 'Video'")).toBeInTheDocument();
  });

  it('disables confirm with the add-a-step line as its description when no source exists', async () => {
    const { onConfirm, user } = renderDialog('still', {
      steps: [{ order: 1, type: 'llm.text', name: 'Write' }],
    });

    const confirm = screen.getByRole('button', { name: 'Add step' });
    expect(confirm).toBeDisabled();
    const line = screen.getByText('Add a step that downloads or receives an image first.');
    expect(confirm.getAttribute('aria-describedby')).toContain(line.id);
    await user.click(confirm);
    expect(onConfirm).not.toHaveBeenCalled();
  });

  it('shows a file-reference refusal of its own step in the UI language, never the server sentence', () => {
    renderDialog('flip', {
      steps: [{ order: 1, type: 'fetch_video', name: 'Fetch' }],
      refusal: refusedAt(
        0,
        "outputInputs reads 'source_video' from step 1, which records only: audio, video",
      ),
    });

    expect(document.body.textContent).not.toMatch(/records only/);
    expect(screen.getByText(/no longer produced by step 1/)).toBeInTheDocument();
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
