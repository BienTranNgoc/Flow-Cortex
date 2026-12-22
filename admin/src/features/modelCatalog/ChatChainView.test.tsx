import { MeResponsePermissionsItem, setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {
  ADMIN_ME,
  renderRoute,
  staffMe,
  stubApi,
  type Handler,
  type RecordedCall,
} from '../../test/fakeApi';
import { ModelCatalogPage } from './ModelCatalogPage';

const ME_PATH = 'GET /api/v1/auth/me';
const LIST_PATH = 'GET /api/v1/admin/ai/capabilities';
const READ_PATH = 'GET /api/v1/admin/ai/chat-chain';
const SAVE_PATH = 'PUT /api/v1/admin/ai/chat-chain';
const LITE = 'gemini-3.5-flash-lite';
const FLASH = 'gemini-3.8-flash';

function chain(models: string[] = [], overrides: object = {}) {
  return {
    slot: 'chat',
    models,
    defaultModel: 'gemini-3.5-flash',
    candidates: [
      { modelKey: LITE, providerKey: 'gemini', adapterStatus: 'READY', active: true },
      { modelKey: FLASH, providerKey: 'gemini', adapterStatus: 'READY', active: true },
    ],
    ...overrides,
  };
}

async function openTab(routes: Record<string, Handler>, me: object = ADMIN_ME) {
  const calls = stubApi({
    [ME_PATH]: { status: 200, body: me },
    [LIST_PATH]: { status: 200, body: { uncatalogued: [], capabilities: [] } },
    ...routes,
  });
  renderRoute('/model-catalog', '/model-catalog', <ModelCatalogPage />);
  await userEvent.click(await screen.findByRole('tab', { name: 'Chat models' }));
  return calls;
}

const listed = () =>
  within(screen.getByRole('list', { name: 'Chat models in the order they are asked' }))
    .getAllByRole('listitem')
    .map((item) => item.querySelector('code')?.textContent);

const saves = (calls: RecordedCall[]) => calls.filter((call) => call.method === 'PUT');

beforeEach(() => setToken('admin-token-chat-chain', true));
afterEach(() => {
  setToken(null);
  vi.unstubAllGlobals();
});

describe('ChatChainView', () => {
  it('names the default model while nothing is chosen, then adds and saves a chain in order', async () => {
    const calls = await openTab({
      [READ_PATH]: { status: 200, body: chain() },
      [SAVE_PATH]: { status: 200, body: chain([LITE, FLASH]) },
    });
    expect(await screen.findByText('gemini-3.5-flash')).toBeInTheDocument();

    const select = await screen.findByRole('combobox', { name: 'Add a model' });
    await userEvent.selectOptions(select, LITE);
    await userEvent.click(screen.getByRole('button', { name: 'Add' }));
    expect(within(select).queryByRole('option', { name: LITE })).not.toBeInTheDocument();
    await userEvent.selectOptions(select, FLASH);
    await userEvent.click(screen.getByRole('button', { name: 'Add' }));
    expect(saves(calls)).toHaveLength(0);
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Saved. New chat turns use this list.')).toBeInTheDocument();
    expect(saves(calls)[0]?.body).toEqual({ models: [LITE, FLASH] });
    expect(listed()).toEqual([LITE, FLASH]);
  });

  it('moves a model with the keyboard and saves the new order', async () => {
    const calls = await openTab({
      [READ_PATH]: { status: 200, body: chain([LITE, FLASH]) },
      [SAVE_PATH]: { status: 200, body: chain([FLASH, LITE]) },
    });

    (await screen.findByRole('button', { name: `Move ${FLASH} up` })).focus();
    await userEvent.keyboard('{Enter}');

    expect(listed()).toEqual([FLASH, LITE]);
    expect(screen.getByRole('button', { name: `Move ${FLASH} up` })).toHaveFocus();
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(saves(calls)[0]?.body).toEqual({ models: [FLASH, LITE] }));
  });

  it('goes back to the default when every model is removed', async () => {
    const calls = await openTab({
      [READ_PATH]: { status: 200, body: chain([LITE]) },
      [SAVE_PATH]: { status: 200, body: chain() },
    });

    await userEvent.click(await screen.findByRole('button', { name: `Remove ${LITE}` }));
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));

    await waitFor(() => expect(saves(calls)[0]?.body).toEqual({ models: [] }));
    expect(screen.getByText('gemini-3.5-flash')).toBeInTheDocument();
  });

  it('shows the refusal of the server and keeps the draft, which can be discarded', async () => {
    await openTab({
      [READ_PATH]: { status: 200, body: chain([LITE, FLASH]) },
      [SAVE_PATH]: {
        status: 400,
        body: { status: 400, detail: 'Invalid', errors: { models: 'This model cannot chat.' } },
      },
    });

    await userEvent.click(await screen.findByRole('button', { name: `Remove ${LITE}` }));
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('This model cannot chat.');
    expect(listed()).toEqual([FLASH]);
    await userEvent.click(screen.getByRole('button', { name: 'Discard changes' }));
    expect(listed()).toEqual([LITE, FLASH]);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('marks a chosen model that can no longer serve the chat or is switched off', async () => {
    await openTab({
      [READ_PATH]: {
        status: 200,
        body: chain(['gone-model', LITE], {
          candidates: [
            { modelKey: LITE, providerKey: 'gemini', adapterStatus: 'READY', active: false },
          ],
        }),
      },
    });

    expect(await screen.findByText('Can no longer serve the chat')).toBeInTheDocument();
    expect(screen.getByText('Switched off')).toBeInTheDocument();
  });

  it('shows the list without any control to a caller who may only view', async () => {
    await openTab(
      { [READ_PATH]: { status: 200, body: chain([LITE]) } },
      staffMe('SUPPORT', [MeResponsePermissionsItem.aimodelview]),
    );

    expect(await screen.findByText('You can view this list but not change it.')).toBeVisible();
    expect(listed()).toEqual([LITE]);
    expect(screen.queryByRole('button', { name: 'Save' })).not.toBeInTheDocument();
    expect(screen.queryByRole('combobox')).not.toBeInTheDocument();
  });

  it('offers a retry when the list cannot be loaded', async () => {
    let failing = true;
    await openTab({
      [READ_PATH]: () =>
        failing ? { status: 500, body: { status: 500 } } : { status: 200, body: chain([FLASH]) },
    });

    const retry = await screen.findByRole('button', { name: 'Retry' });
    failing = false;
    await userEvent.click(retry);

    await waitFor(() => expect(listed()).toEqual([FLASH]));
  });
});
