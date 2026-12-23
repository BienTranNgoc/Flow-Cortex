import { setToken } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { AccountCacheReset } from '../../../app/AccountCacheReset';
import { renderRoute, stubApi, type Handler } from '../../../test/fakeApi';
import { jwt } from '../../../test/jwt';
import { saveTextFile } from '../../workflow/browser';
import { MemoryPage } from './MemoryPage';

vi.mock('../../workflow/browser', () => ({ saveTextFile: vi.fn() }));

// jsdom's Blob lacks the text() every browser has.
Blob.prototype.text ??= function text(this: Blob) {
  return new Promise<string>((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(reader.result as string);
    reader.onerror = () => reject(reader.error ?? new Error('unreadable blob'));
    reader.readAsText(this);
  });
};

// jsdom has no showModal/close.
HTMLDialogElement.prototype.showModal ??= function showModal(this: HTMLDialogElement) {
  this.open = true;
};
HTMLDialogElement.prototype.close ??= function close(this: HTMLDialogElement) {
  this.open = false;
};

const MEMORY = '/api/v1/chat/memory';
const AT = '2026-12-01T10:00:00Z';
const TONE = { id: 'f1', topic: 'other', label: 'Tone', value: 'friendly', source: 'learned', updatedAt: AT };
const SHOP = { id: 'f2', topic: 'brand', label: 'Shop', value: 'Lan Coffee', source: 'member', updatedAt: AT };

function renderPage(routes: Record<string, Handler>, list: object = {}) {
  const calls = stubApi({
    [`GET ${MEMORY}`]: { status: 200, body: { items: [TONE, SHOP], enabled: true, memberEnabled: true, ...list } },
    ...routes,
  });
  renderRoute(
    '/chat/memory',
    '/chat/memory',
    <>
      <AccountCacheReset />
      <MemoryPage />
    </>,
  );
  return calls;
}

afterEach(() => {
  setToken(null);
  vi.unstubAllGlobals();
  vi.mocked(saveTextFile).mockClear();
});

describe('MemoryPage', () => {
  it('lists the facts under their topics in a fixed order', async () => {
    renderPage({});

    const list = await screen.findByRole('list', { name: 'Remembered facts' });

    expect(within(list).getAllByRole('listitem').map((item) => item.textContent)).toEqual([
      'Brand and business',
      expect.stringContaining('ShopLan CoffeeWritten by you'),
      'Other',
      expect.stringContaining('TonefriendlyLearned from chat'),
    ]);
  });

  it('saves an edited fact, moves it to its new topic and keeps focus on its edit button', async () => {
    let tone = TONE;
    const calls = renderPage({
      [`GET ${MEMORY}`]: () => ({
        status: 200,
        body: { items: [tone, SHOP], enabled: true, memberEnabled: true },
      }),
      [`PUT ${MEMORY}/f1`]: () => {
        tone = { ...TONE, topic: 'style', value: 'calm', source: 'member' };
        return { status: 200, body: tone };
      },
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Edit Tone' }));
    const value = screen.getByRole('textbox', { name: 'What Nodi should remember' });
    expect(value).toHaveFocus();
    await userEvent.clear(value);
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(value).toHaveAccessibleDescription('Enter 1 to 300 characters.');
    await userEvent.type(value, 'calm');
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Topic' }), 'style');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByRole('heading', { name: 'Tone and style' })).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Edit Tone' })).toHaveFocus());
    expect(calls.find((call) => call.method === 'PUT')?.body).toEqual({
      topic: 'style',
      label: 'Tone',
      value: 'calm',
    });
  });

  it('keeps the typed text and shows the reason when the server refuses an edit', async () => {
    renderPage({
      [`PUT ${MEMORY}/f1`]: {
        status: 400,
        body: { status: 400, detail: 'Invalid.', errors: { value: 'No contact details.' } },
      },
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Edit Tone' }));
    const value = screen.getByRole('textbox', { name: 'What Nodi should remember' });
    await userEvent.type(value, ' 0912345678');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('No contact details.');
    expect(value).toHaveValue('friendly 0912345678');
  });

  it('shows the earlier versions and restores one', async () => {
    const version = { version: 1, topic: 'style', label: 'Tone', value: 'formal', source: 'learned', writtenAt: AT };
    const calls = renderPage({
      [`GET ${MEMORY}/f1/versions`]: { status: 200, body: [version] },
      [`GET ${MEMORY}/f2/versions`]: { status: 200, body: [] },
      [`POST ${MEMORY}/f1/versions/1/restore`]: { status: 200, body: { ...TONE, value: 'formal' } },
    });

    const open = await screen.findByRole('button', { name: 'Earlier versions of Tone' });
    expect(open).toHaveAttribute('aria-expanded', 'false');
    await userEvent.click(open);
    await userEvent.click(await screen.findByRole('button', { name: 'Restore: formal' }));

    expect(await screen.findByText(/^Restored\./)).toBeInTheDocument();
    expect(calls.some((call) => call.method === 'POST')).toBe(true);

    await userEvent.click(screen.getByRole('button', { name: 'Earlier versions of Shop' }));
    expect(await screen.findByText('This fact has not changed yet.')).toBeInTheDocument();
  });

  it('switches remembering off for the member and keeps the facts listed', async () => {
    let memberEnabled = true;
    const calls = renderPage({
      [`GET ${MEMORY}`]: () => ({ status: 200, body: { items: [TONE], enabled: true, memberEnabled } }),
      [`PUT ${MEMORY}/settings`]: () => {
        memberEnabled = false;
        return { status: 200, body: { enabled: false } };
      },
    });

    const toggle = await screen.findByRole('switch', { name: 'Let Nodi remember things about me' });
    expect(toggle).toBeChecked();
    await userEvent.click(toggle);

    await waitFor(() => expect(toggle).not.toBeChecked());
    expect(toggle).toHaveAccessibleDescription(/^Off: Nodi neither learns/);
    expect(calls.find((call) => call.method === 'PUT')?.body).toEqual({ enabled: false });
    expect(screen.getByText('friendly')).toBeInTheDocument();
  });

  it('says so when the switch or the download fails', async () => {
    renderPage({
      [`PUT ${MEMORY}/settings`]: { status: 500, body: { status: 500, detail: 'Try later.' } },
      [`GET ${MEMORY}/export`]: { status: 500, body: { status: 500 } },
    });

    await userEvent.click(await screen.findByRole('switch'));
    expect(await screen.findByText('Try later.')).toBeInTheDocument();
    expect(screen.getByRole('switch')).toBeChecked();
    await userEvent.click(screen.getByRole('button', { name: 'Download as a file' }));
    expect(await screen.findByText(/Could not download/)).toBeInTheDocument();
    expect(saveTextFile).not.toHaveBeenCalled();
  });

  it('saves the export as a file', async () => {
    renderPage({ [`GET ${MEMORY}/export`]: { status: 200, body: { facts: [] } } });

    await userEvent.click(await screen.findByRole('button', { name: 'Download as a file' }));

    await waitFor(() => expect(saveTextFile).toHaveBeenCalledWith('nodi-memory.json', '{"facts":[]}'));
  });

  it("drops the delete-all question when another account takes the tab, so it cannot empty that member's memory", async () => {
    setToken(jwt('a'), true);
    let items = [TONE];
    const calls = renderPage({
      [`GET ${MEMORY}`]: () => ({ status: 200, body: { items, enabled: true, memberEnabled: true } }),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Delete all' }));
    expect(screen.getByRole('dialog')).toBeInTheDocument();

    items = [SHOP];
    act(() => setToken(jwt('b'), true));

    expect(await screen.findByText('Lan Coffee')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(calls.filter((call) => call.method === 'DELETE')).toEqual([]);
  });

  it('deletes a fact and moves focus to the next one shown', async () => {
    let items = [TONE, SHOP];
    renderPage({
      [`GET ${MEMORY}`]: () => ({ status: 200, body: { items, enabled: true, memberEnabled: true } }),
      [`DELETE ${MEMORY}/f2`]: () => {
        items = [TONE];
        return { status: 204 };
      },
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Delete Shop' }));

    await waitFor(() => expect(screen.getByRole('button', { name: 'Delete Tone' })).toHaveFocus());
    expect(screen.queryByText('Lan Coffee')).not.toBeInTheDocument();
  });
});
