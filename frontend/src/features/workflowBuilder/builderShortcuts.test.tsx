import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { SHORTCUTS, shortcutOf } from './builderShortcuts';
import { stubBuilderApi, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [
  { id: 'a', type: 'echo', name: 'A' },
  { id: 'b', type: 'echo', name: 'B' },
];

function open() {
  renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
  return userEvent.setup();
}

const palette = () => screen.queryByRole('dialog', { name: 'Add a step' });

describe('builder shortcuts', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it('does nothing for n and d typed in a field', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Edit A' }));
    const name = screen.getByRole('textbox', { name: 'Name' });

    await user.click(name);
    await user.keyboard('nd');

    expect(name).toHaveValue('And');
    expect(palette()).toBeNull();
    expect(writes(calls)).toHaveLength(0);
  });

  it('opens the palette for N with focus on a row', async () => {
    stubBuilderApi({ steps: STEPS });
    const user = open();
    const edit = await screen.findByRole('button', { name: 'Edit A' });
    edit.focus();

    await user.keyboard('n');

    expect(await screen.findByRole('dialog', { name: 'Add a step' })).toBeVisible();
  });

  it('lists every shortcut for ? and Escape closes the list', async () => {
    stubBuilderApi({ steps: STEPS });
    const user = open();
    (await screen.findByRole('button', { name: 'Edit A' })).focus();

    await user.keyboard('?');

    const dialog = await screen.findByRole('dialog', { name: 'Keyboard shortcuts' });
    expect(within(dialog).getAllByRole('term')).toHaveLength(SHORTCUTS.length);
    fireEvent(dialog, new Event('cancel', { cancelable: true }));
    await waitFor(() => expect(dialog).not.toHaveAttribute('open'));
  });

  it('flushes a pending write at once for Ctrl+S and keeps the browser dialog shut', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Edit A' }));
    fireEvent.change(screen.getByRole('textbox', { name: 'Name' }), { target: { value: 'Fast' } });
    expect(writes(calls)).toHaveLength(0);

    const press = new KeyboardEvent('keydown', {
      key: 's',
      ctrlKey: true,
      bubbles: true,
      cancelable: true,
    });
    act(() => {
      document.body.dispatchEvent(press);
    });

    expect(press.defaultPrevented).toBe(true);
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({ name: 'Fast' });
  });

  it('does nothing for n with focus on the page header', async () => {
    stubBuilderApi({ steps: STEPS });
    const user = open();
    const rename = await screen.findByRole('button', { name: 'Rename' });
    rename.focus();

    await user.keyboard('n');

    expect(palette()).toBeNull();
  });

  it('undoes with Ctrl+Z from a row and moves the selected step with Alt+ArrowUp', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Edit B' }));
    screen.getByRole('button', { name: 'Edit B' }).focus();

    await user.keyboard('{Alt>}{ArrowUp}{/Alt}');
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({ stepIds: ['b', 'a'] });

    await user.keyboard('{Control>}z{/Control}');
    await waitFor(() => expect(writes(calls)).toHaveLength(2));
    expect(writes(calls)[1]?.body).toEqual({ stepIds: ['a', 'b'] });
  });

  it('maps keys to actions', () => {
    const key = (init: Partial<KeyboardEvent> & { key: string }) =>
      shortcutOf({ ctrlKey: false, metaKey: false, shiftKey: false, altKey: false, ...init });
    expect(key({ key: 'N' })).toBe('add');
    expect(key({ key: 'z', metaKey: true, shiftKey: true })).toBe('redo');
    expect(key({ key: 'y', ctrlKey: true })).toBe('redo');
    expect(key({ key: 'ArrowDown', altKey: true })).toBe('moveDown');
    expect(key({ key: 'x' })).toBeNull();
  });
});
