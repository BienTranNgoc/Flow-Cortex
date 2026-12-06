import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi } from '../../../test/fakeApi';
import { stubModalDialog } from '../../../test/modalDialog';
import { RollbackConfirm } from './RollbackConfirm';
import { version, VERSIONS } from './versionsFixtures';

const ROLLBACK = `POST ${VERSIONS}/2/rollback`;
const noop = () => {};

async function openDialog() {
  const user = userEvent.setup();
  const opener = screen.getByRole('button', { name: 'Roll back' });
  await user.click(opener);
  const dialog = await screen.findByRole('dialog', { name: 'Roll back to version 2?' });
  return { user, opener, dialog };
}

describe('RollbackConfirm', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
  });
  afterEach(() => {
    restore();
  });

  function setup() {
    const calls = stubApi({
      [ROLLBACK]: { status: 201, body: { version: version(3), deduplicated: false } },
    });
    renderRoute(
      '/',
      '/',
      <RollbackConfirm workflowId="w1" version={2} onNotice={noop} onProblem={noop} />,
    );
    return calls;
  }

  it('says the live draft is overwritten, sends one POST on confirm and returns focus to Roll back', async () => {
    const calls = setup();
    const { user, opener, dialog } = await openDialog();

    expect(dialog).toHaveTextContent(
      'The live draft steps and name will be overwritten by this version.',
    );
    expect(calls.filter((call) => call.method === 'POST')).toHaveLength(0);
    await user.click(within(dialog).getByRole('button', { name: 'Roll back' }));

    await vi.waitFor(() => expect(calls.filter((call) => call.method === 'POST')).toHaveLength(1));
    expect(dialog).not.toHaveAttribute('open');
    expect(document.activeElement).toBe(opener);
  });

  it('sends nothing on Cancel and returns focus to Roll back', async () => {
    const calls = setup();
    const { user, opener, dialog } = await openDialog();
    expect(within(dialog).getByRole('button', { name: 'Cancel' })).toHaveFocus();

    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));

    expect(dialog).not.toHaveAttribute('open');
    expect(calls).toHaveLength(0);
    expect(document.activeElement).toBe(opener);
  });

  it('sends nothing on Escape and returns focus to Roll back', async () => {
    const calls = setup();
    const { user, opener, dialog } = await openDialog();

    await user.keyboard('{Escape}');

    expect(dialog).not.toHaveAttribute('open');
    expect(calls).toHaveLength(0);
    expect(document.activeElement).toBe(opener);
  });
});
