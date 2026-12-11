import { setToken, MeResponsePermissionsItem } from '@flow-cortex/api-client';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import i18n from '../../lib/i18n';
import { stubDialogElement } from '../../test/dialog';
import {
  ADMIN_ME,
  renderRoute,
  staffMe,
  stubApi,
  type FakeReply,
  type RecordedCall,
} from '../../test/fakeApi';
import { capabilityRow, modelRow } from './catalogFixtures';
import { CapabilityPage } from './CapabilityPage';

const ME_PATH = 'GET /api/v1/auth/me';
const DETAIL_PATH = 'GET /api/v1/admin/ai/capabilities/generate_video';
const MODELS_PATH = 'GET /api/v1/admin/ai/capabilities/generate_video/models';
const SWITCH_PATH = 'PUT /api/v1/admin/ai/capabilities/generate_video/enabled';

const VIEW_ONLY = staffMe('SUPPORT', [MeResponsePermissionsItem.aimodelview]);

function modelsPage(items = [modelRow()]) {
  return { status: 200, body: { items, page: 0, size: 50, total: items.length } };
}

function stubCatalog(
  extra: Record<string, FakeReply | (() => FakeReply | Promise<FakeReply>)> = {},
  capability = capabilityRow({ capability: 'generate_video' }),
  me: object = ADMIN_ME,
): RecordedCall[] {
  return stubApi({
    [ME_PATH]: { status: 200, body: me },
    [DETAIL_PATH]: { status: 200, body: capability },
    [MODELS_PATH]: modelsPage(),
    ...extra,
  });
}

function renderPage() {
  return renderRoute(
    '/model-catalog/:capability',
    '/model-catalog/generate_video',
    <CapabilityPage />,
  );
}

const switchCalls = (calls: RecordedCall[]) => calls.filter((call) => call.method === 'PUT');

beforeEach(() => setToken('admin-token-capability', true));
afterEach(async () => {
  setToken(null);
  vi.unstubAllGlobals();
  await i18n.changeLanguage('en');
});

describe('CapabilityPage', () => {
  stubDialogElement();

  it('lets an ai.model.update holder switch a capability off after a confirmation that states what is refused', async () => {
    const calls = stubCatalog({
      [SWITCH_PATH]: { status: 200, body: capabilityRow({ enabled: false }) },
    });
    renderPage();

    await userEvent.click(await screen.findByRole('switch', { name: 'Capability is on' }));

    const dialog = await screen.findByRole('dialog');
    expect(dialog).toHaveTextContent('Switch off generate_video?');
    expect(dialog).toHaveTextContent('Saving and starting a workflow with this step is refused');
    expect(dialog).toHaveTextContent('calls one holding it');
    expect(switchCalls(calls)).toHaveLength(0);

    await userEvent.click(screen.getByRole('button', { name: 'Switch off' }));

    await waitFor(() => expect(switchCalls(calls)).toHaveLength(1));
    expect(switchCalls(calls)[0]?.path).toBe(
      '/api/v1/admin/ai/capabilities/generate_video/enabled',
    );
    expect(switchCalls(calls)[0]?.body).toEqual({ enabled: false });
  });

  it('sends one write while the first is pending', async () => {
    let release: (reply: FakeReply) => void = () => {};
    const pending = new Promise<FakeReply>((resolve) => {
      release = resolve;
    });
    const calls = stubCatalog({ [SWITCH_PATH]: () => pending });
    renderPage();
    await userEvent.click(await screen.findByRole('switch', { name: 'Capability is on' }));

    const confirm = await screen.findByRole('button', { name: 'Switch off' });
    await userEvent.click(confirm);
    await userEvent.click(screen.getByRole('button', { name: 'Saving…' }));

    expect(switchCalls(calls)).toHaveLength(1);
    release({ status: 200, body: capabilityRow({ enabled: false }) });
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('shows the server message of a failed write and keeps the stored state', async () => {
    stubCatalog({
      [SWITCH_PATH]: { status: 404, body: { status: 404, detail: 'Capability is gone.' } },
    });
    renderPage();
    await userEvent.click(await screen.findByRole('switch', { name: 'Capability is on' }));

    await userEvent.click(await screen.findByRole('button', { name: 'Switch off' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Capability is gone.');
    expect(screen.getByRole('switch', { name: 'Capability is on' })).toBeChecked();
  });

  it('switches a capability back on without a confirmation', async () => {
    const calls = stubCatalog(
      { [SWITCH_PATH]: { status: 200, body: capabilityRow({ enabled: true }) } },
      capabilityRow({ capability: 'generate_video', enabled: false }),
    );
    renderPage();

    await userEvent.click(await screen.findByRole('switch', { name: 'Capability is on' }));

    await waitFor(() => expect(switchCalls(calls)).toHaveLength(1));
    expect(switchCalls(calls)[0]?.body).toEqual({ enabled: true });
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('shows a view-only admin the state and no switch', async () => {
    stubCatalog({}, capabilityRow({ capability: 'generate_video', enabled: false }), VIEW_ONLY);
    renderPage();

    expect(await screen.findByText('Off')).toBeInTheDocument();
    await screen.findByRole('table');
    expect(screen.queryByRole('switch', { name: 'Capability is on' })).not.toBeInTheDocument();
  });

  it('shows the routing note only where the catalog does not route the model', async () => {
    stubCatalog({}, capabilityRow({ capability: 'generate_video', modelRouted: false }));
    const first = renderPage();
    expect(await screen.findByText(/Model rows are a catalog only for now/)).toBeInTheDocument();
    first.unmount();

    stubCatalog({}, capabilityRow({ capability: 'generate_video', modelRouted: true }));
    renderPage();
    expect(
      await screen.findByText('Runs of this capability pick their model from the catalog.'),
    ).toBeInTheDocument();
    expect(screen.queryByText(/Model rows are a catalog only for now/)).not.toBeInTheDocument();
  });

  it('shows the resolution of the capability with its runnable models', async () => {
    stubCatalog(
      {},
      capabilityRow({
        capability: 'generate_video',
        resolution: { status: 'AMBIGUOUS', runnableModelKeys: ['a', 'b'] },
      }),
    );
    renderPage();

    expect(await screen.findByText('Several runnable models')).toBeInTheDocument();
    expect(screen.getByText('Runnable models: a, b')).toBeInTheDocument();
  });

  it('shows the adapter state of a model row in English and in Vietnamese', async () => {
    const row = modelsPage([modelRow({ adapterStatus: 'PROVIDER_NOT_REGISTERED' })]);
    stubCatalog({ [MODELS_PATH]: row });
    const english = renderPage();
    expect(await screen.findByText('Provider not registered')).toBeInTheDocument();
    english.unmount();

    await i18n.changeLanguage('vi');
    stubCatalog({ [MODELS_PATH]: row });
    renderPage();
    expect(await screen.findByText('Nhà cung cấp chưa đăng ký')).toBeInTheDocument();
  });
});
