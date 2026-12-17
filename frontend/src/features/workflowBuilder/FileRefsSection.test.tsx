import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import type { StepFiles } from '@flow-cortex/api-client';
import type { EarlierStep, FileFault, FileEnv } from './fileRefs';
import { FileRefsSection, type FileReport } from './FileRefsSection';
import { portsSnapshot } from './stepParamSnapshot';

const filesOf = (type: string | undefined): StepFiles | undefined =>
  type === undefined ? undefined : portsSnapshot.types[type];

function envOf(type: string, steps: readonly string[], order = steps.length + 1): FileEnv {
  const earlier: EarlierStep[] = steps.map((stepType, index) => ({
    order: index + 1,
    type: stepType,
    name: `Source ${index + 1}`,
  }));
  return { files: filesOf(type) as StepFiles, order, steps: earlier, filesOf };
}

interface Extra {
  stored?: unknown;
  preselect?: boolean;
  revealAll?: boolean;
  faults?: readonly FileFault[];
  order?: number;
}

/** Keeps the latest report, as the dialog and panel do. */
function renderSection(type: string, steps: readonly string[], extra: Extra = {}) {
  const reports: FileReport[] = [];
  const onChange = vi.fn((report: FileReport) => reports.push(report));
  function Host() {
    const [, setCount] = useState(0);
    return (
      <FileRefsSection
        env={envOf(type, steps, extra.order)}
        stored={extra.stored}
        preselect={extra.preselect ?? true}
        revealAll={extra.revealAll ?? true}
        faults={extra.faults ?? []}
        describeId="no-source"
        onChange={(report) => {
          onChange(report);
          setCount((count) => count + 1);
        }}
      />
    );
  }
  render(<Host />);
  return { reports, last: () => reports.at(-1) as FileReport, user: userEvent.setup() };
}

const item = (stepOrder: number, outputName: string, inputKey: string, optional = false) => ({
  stepOrder,
  outputName,
  inputKey,
  optional,
});

describe('FileRefsSection', () => {
  it('is a fieldset with a legend and a select named after the slot and «required»', () => {
    renderSection('flip', ['fetch_video']);

    const group = screen.getByRole('group', { name: 'Files from earlier steps' });
    const select = within(group).getByRole('combobox', { name: /Video.*required/ });
    expect(select).toBeInTheDocument();
  });

  it('names an optional slot «optional»', () => {
    renderSection('probe', ['fetch_video']);

    expect(screen.getByRole('combobox', { name: /Media file.*optional/ })).toBeInTheDocument();
  });

  it('writes each option as step number, step name and output label, grouped by source step', () => {
    renderSection('flip', ['fetch_video', 'fetch_video']);

    const select = screen.getByRole('combobox', { name: /Video/ });
    const options = within(select)
      .getAllByRole('option')
      .map((option) => option.textContent);
    expect(options).toEqual([
      'Choose a source file',
      'Step 1 · Source 1 → Video',
      'Step 2 · Source 2 → Video',
    ]);
    expect(
      within(select)
        .getAllByRole('group')
        .map((group) => group.getAttribute('label')),
    ).toEqual(['Step 1 · Source 1', 'Step 2 · Source 2']);
  });

  it('preselects the only fitting output and marks it Preselected', () => {
    const { last } = renderSection('flip', ['fetch_video']);

    const select = screen.getByRole('combobox', { name: /Video/ });
    expect(select).toHaveValue('1:video');
    expect(screen.getByText('Preselected')).toBeInTheDocument();
    expect(last().list).toEqual([item(1, 'video', 'video')]);
    expect(last().ok).toBe(true);
  });

  it('leaves the select empty when several outputs fit, and reports the slot as empty', () => {
    const { last } = renderSection('flip', ['fetch_video', 'fetch_video']);

    expect(screen.getByRole('combobox', { name: /Video/ })).toHaveValue('');
    expect(screen.queryByText('Preselected')).toBeNull();
    expect(last()).toMatchObject({ list: undefined, ok: false, missingSource: false });
  });

  it('drops the Preselected mark once the member chooses', async () => {
    const { user, last } = renderSection('still', ['ingest_image']);
    expect(screen.getByText('Preselected')).toBeInTheDocument();

    await user.selectOptions(screen.getByRole('combobox', { name: /Image/ }), '');
    expect(screen.queryByText('Preselected')).toBeNull();
    await user.selectOptions(screen.getByRole('combobox', { name: /Image/ }), '1:image');

    expect(screen.queryByText('Preselected')).toBeNull();
    expect(last().list).toEqual([item(1, 'image', 'image')]);
  });

  it('says which step to add first when no earlier step fits, and reports a missing source', () => {
    const { last } = renderSection('still', ['llm.text']);

    const line = screen.getByText('Add a step that downloads or receives an image first.');
    expect(line).toHaveAttribute('id', 'no-source');
    expect(last()).toMatchObject({ missingSource: true, ok: false });
  });

  it('shows the choose error under the empty required select, linked and invalid', () => {
    renderSection('flip', ['fetch_video', 'fetch_video']);

    const select = screen.getByRole('combobox', { name: /Video/ });
    expect(select).toHaveAttribute('aria-invalid', 'true');
    const message = screen.getByText("Choose a file for 'Video'");
    expect(select.getAttribute('aria-describedby')).toContain(message.id);
  });

  it('hides the choose error until revealed', () => {
    renderSection('flip', ['fetch_video', 'fetch_video'], { revealAll: false });

    expect(screen.queryByText("Choose a file for 'Video'")).toBeNull();
    expect(screen.getByRole('combobox', { name: /Video/ })).not.toHaveAttribute('aria-invalid');
  });

  it('offers Run upload as the empty choice of a run-upload slot and never blocks', async () => {
    const { user, last } = renderSection('probe', ['fetch_video']);

    const select = screen.getByRole('combobox', { name: /Media file/ });
    expect(within(select).getAllByRole('option')[0]).toHaveTextContent('Run upload');
    expect(last()).toMatchObject({ list: undefined, ok: true });

    await user.selectOptions(select, '1:video');
    expect(last().list).toEqual([item(1, 'video', 'media', true)]);
    await user.selectOptions(select, '');
    expect(last().list).toBeUndefined();
  });

  it('starts an optional numbered run-upload slot with one row showing Run upload', () => {
    renderSection('render_video', ['fetch_video', 'ingest_image']);

    const select = screen.getByRole('combobox', { name: /Image 1.*optional/ });
    expect(within(select).getAllByRole('option')[0]).toHaveTextContent('Run upload');
  });

  it('adds and removes numbered rows: minimum, remove names its row, keys stay contiguous', async () => {
    const steps = ['ingest_video', 'ingest_video', 'ingest_video'];
    const { user, last } = renderSection('concat_video', steps, {
      stored: [item(1, 'video', 'clip_1'), item(2, 'video', 'clip_2'), item(3, 'video', 'clip_3')],
    });

    expect(screen.getAllByRole('combobox', { name: /^Clip \d/ })).toHaveLength(3);
    await user.click(screen.getByRole('button', { name: 'Remove Clip 2' }));

    expect(screen.getAllByRole('combobox', { name: /^Clip \d/ })).toHaveLength(2);
    expect(last().list).toEqual([item(1, 'video', 'clip_1'), item(3, 'video', 'clip_2')]);
    // Two rows is the minimum: the remove buttons are disabled.
    expect(screen.getByRole('button', { name: 'Remove Clip 1' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Remove Clip 2' })).toBeDisabled();

    await user.click(screen.getByRole('button', { name: 'Add Clip' }));
    expect(screen.getAllByRole('combobox', { name: /^Clip \d/ })).toHaveLength(3);
  });

  it('shows two empty clip rows with disabled removes in a new concat_video', () => {
    renderSection('concat_video', ['ingest_video', 'ingest_video']);

    expect(screen.getAllByRole('combobox', { name: /^Clip \d/ })).toHaveLength(2);
    for (const name of ['Remove Clip 1', 'Remove Clip 2']) {
      expect(screen.getByRole('button', { name })).toBeDisabled();
    }
  });

  it('moves focus to the select that took the removed row place, or the previous one', async () => {
    const steps = ['ingest_video', 'ingest_video', 'ingest_video'];
    const { user } = renderSection('concat_video', steps, {
      stored: [item(1, 'video', 'clip_1'), item(2, 'video', 'clip_2'), item(3, 'video', 'clip_3')],
    });

    await user.click(screen.getByRole('button', { name: 'Remove Clip 2' }));
    await waitFor(() => expect(screen.getByRole('combobox', { name: /^Clip 2/ })).toHaveFocus());

    await user.click(screen.getByRole('button', { name: 'Add Clip' }));
    await user.click(screen.getByRole('button', { name: 'Remove Clip 3' }));
    await waitFor(() => expect(screen.getByRole('combobox', { name: /^Clip 2/ })).toHaveFocus());
  });

  it('moves focus to the Add button when the last row of a minimum-0 slot is removed', async () => {
    const { user } = renderSection('render_video', ['fetch_video', 'ingest_image'], {
      stored: [item(2, 'image', 'image_1')],
    });

    await user.click(screen.getByRole('button', { name: 'Remove Image 1' }));
    expect(screen.queryByRole('combobox', { name: /^Image 1/ })).toBeNull();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Add Image' })).toHaveFocus());
  });

  it('disables Add at the maximum with the reason «At most N»', () => {
    const steps = Array.from({ length: 21 }, () => 'ingest_video');
    const stored = Array.from({ length: 20 }, (_, index) =>
      item(index + 1, 'video', `clip_${index + 1}`),
    );
    renderSection('concat_video', steps, { stored });

    const add = screen.getByRole('button', { name: 'Add Clip' });
    expect(add).toBeDisabled();
    const reason = screen.getByText('At most 20');
    expect(add.getAttribute('aria-describedby')).toContain(reason.id);
  });

  it('marks a stored output the source no longer produces, keeps it, and offers other options', () => {
    const { reports } = renderSection('still', ['fetch_video', 'ingest_image'], {
      preselect: false,
      stored: [item(1, 'source_video', 'image')],
    });

    const select = screen.getByRole('combobox', { name: /Image/ });
    expect(select).toHaveAttribute('aria-invalid', 'true');
    expect(select).toHaveValue('1:source_video');
    expect(
      within(select).getByRole('option', { name: 'source_video (no longer produced)' }),
    ).toHaveProperty('selected', true);
    // Nothing was changed by showing it.
    expect(reports.every((report) => !report.touched)).toBe(true);
  });

  it('marks a source step that does not exist, or is not earlier', () => {
    renderSection('still', ['fetch_video', 'ingest_image', 'echo'], {
      order: 3,
      preselect: false,
      stored: [item(7, 'image', 'image')],
    });
    expect(screen.getByRole('option', { name: 'Step 7 (missing)' })).toHaveProperty(
      'selected',
      true,
    );
  });

  it('marks a source step after this one', () => {
    renderSection('still', ['fetch_video', 'ingest_image', 'echo'], {
      order: 2,
      preselect: false,
      stored: [item(3, 'image', 'image')],
    });
    expect(screen.getByRole('option', { name: 'Step 3 (after this step)' })).toHaveProperty(
      'selected',
      true,
    );
  });

  it('lists an item for an unknown input key read-only with Remove, and keeps it in the list', async () => {
    const stray = item(1, 'video', 'zz_old');
    const { user, last } = renderSection('flip', ['fetch_video', 'fetch_video'], {
      preselect: false,
      stored: [item(1, 'video', 'video'), stray],
    });

    expect(screen.getByText(/zz_old/)).toBeInTheDocument();
    await user.selectOptions(screen.getByRole('combobox', { name: /Video/ }), '2:video');
    expect(last().list).toEqual([item(2, 'video', 'video'), stray]);

    await user.click(screen.getByRole('button', { name: 'Remove zz_old' }));
    expect(last().list).toEqual([item(2, 'video', 'video')]);
  });

  it('shows a refusal under the row it names, translated', () => {
    renderSection('still', ['fetch_video', 'ingest_image'], {
      preselect: false,
      stored: [item(1, 'source_video', 'image')],
      faults: [
        {
          code: 'UNDECLARED_FILE',
          stepOrder: 1,
          outputName: 'source_video',
          params: { step: 1, file: 'source_video' },
        },
      ],
    });

    const select = screen.getByRole('combobox', { name: /Image/ });
    const message = screen.getByText('The file source_video is no longer produced by step 1.');
    expect(select.getAttribute('aria-describedby')).toContain(message.id);
    expect(screen.queryByText(/records only/)).toBeNull();
  });

  it('shows a rule-code refusal under the row its list index names', () => {
    renderSection('concat_video', ['ingest_video', 'ingest_video'], {
      preselect: false,
      stored: [item(1, 'video', 'clip_1'), item(2, 'video', 'clip_2')],
      faults: [{ code: 'REQUIRED', index: 1, params: {} }],
    });

    const second = screen.getByRole('combobox', { name: /^Clip 2/ });
    const message = screen.getByText('This field is required');
    expect(second.getAttribute('aria-describedby')).toContain(message.id);
    expect(
      screen.getByRole('combobox', { name: /^Clip 1/ }).getAttribute('aria-describedby'),
    ).toBeNull();
  });

  it('shows a refusal that names no row above the rows', () => {
    renderSection('flip', ['fetch_video'], {
      faults: [{ code: 'NEEDS_EARLIER_FILE', params: {} }],
    });

    expect(
      screen.getByText('Choose the files this step reads from earlier steps.'),
    ).toBeInTheDocument();
  });
});
