import type { WorkflowVersionDiffResponse } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi } from '../../../test/fakeApi';
import { stubModalDialog } from '../../../test/modalDialog';
import { requestedUrls, version } from './versionsFixtures';
import { VersionDiffDialog } from './VersionDiffDialog';

const DIFF = 'GET /api/v1/workflows/w1/diff';
const noop = () => {};

const diff = (skeleton: boolean): WorkflowVersionDiffResponse => ({
  source: { ref: 'draft' },
  target: { ref: '3', version: 3 },
  skeleton,
  name: { changed: false },
  inputFormChanged: false,
  steps: [
    { stepId: 's1', status: 'added', name: 'Summarise', type: 'llm', changedFields: [] },
    {
      stepId: 's2',
      status: 'modified',
      name: 'Fetch',
      type: 'fetch_video',
      changedFields: ['url'],
    },
  ],
});

async function openDialog(owned: boolean) {
  renderRoute(
    '/',
    '/',
    <VersionDiffDialog
      workflowId="w1"
      owned={owned}
      versions={[version(3), version(2)]}
      onEffect={noop}
    />,
  );
  const user = userEvent.setup();
  await user.click(screen.getByRole('button', { name: 'Compare versions' }));
  const dialog = await screen.findByRole('dialog', { name: 'Compare versions' });
  return { user, dialog };
}

describe('VersionDiffDialog', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
  });
  afterEach(() => {
    restore();
  });

  it('requests draft against version 3 once and lists the added and changed steps', async () => {
    stubApi({ [DIFF]: { status: 200, body: diff(false) } });
    const { user, dialog } = await openDialog(true);

    await user.selectOptions(within(dialog).getByLabelText('From'), 'draft');
    await user.selectOptions(within(dialog).getByLabelText('To'), '3');
    await user.click(within(dialog).getByRole('button', { name: 'Show differences' }));

    expect(await within(dialog).findByRole('cell', { name: 'Added' })).toBeInTheDocument();
    expect(within(dialog).getByRole('cell', { name: 'Changed' })).toBeInTheDocument();
    expect(requestedUrls()).toEqual(['/api/v1/workflows/w1/diff?source=draft&target=3']);
  });

  it('says the input form changed instead of "no differences"', async () => {
    stubApi({
      [DIFF]: { status: 200, body: { ...diff(false), steps: [], inputFormChanged: true } },
    });
    const { user, dialog } = await openDialog(true);
    await user.selectOptions(within(dialog).getByLabelText('From'), 'draft');
    await user.selectOptions(within(dialog).getByLabelText('To'), '3');
    await user.click(within(dialog).getByRole('button', { name: 'Show differences' }));

    expect(await within(dialog).findByText('The input form changed.')).toBeInTheDocument();
    expect(within(dialog).queryByText('No differences.')).not.toBeInTheDocument();
  });

  it('does not offer draft to a non-owner', async () => {
    stubApi({});
    const { dialog } = await openDialog(false);

    for (const label of ['From', 'To']) {
      const options = within(within(dialog).getByLabelText(label)).getAllByRole('option');
      expect(options.map((option) => option.textContent)).toEqual([
        'Choose...',
        'Published',
        'Version 3',
        'Version 2',
      ]);
    }
  });

  it('says step contents are hidden and lists names and types only for a skeleton answer', async () => {
    stubApi({ [DIFF]: { status: 200, body: diff(true) } });
    const { user, dialog } = await openDialog(false);

    await user.selectOptions(within(dialog).getByLabelText('From'), '2');
    await user.selectOptions(within(dialog).getByLabelText('To'), '3');
    await user.click(within(dialog).getByRole('button', { name: 'Show differences' }));

    expect(
      await within(dialog).findByText(
        'Step contents are hidden because you do not own this workflow.',
      ),
    ).toBeInTheDocument();
    expect(within(dialog).getByRole('rowheader', { name: 'Summarise' })).toBeInTheDocument();
    expect(
      within(dialog).queryByRole('columnheader', { name: 'Changed fields' }),
    ).not.toBeInTheDocument();
  });
});
