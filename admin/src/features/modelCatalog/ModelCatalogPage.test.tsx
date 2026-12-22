import { setToken } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import { ADMIN_ME, renderRoute, stubApi } from '../../test/fakeApi';
import { capabilityRow } from './catalogFixtures';
import { ModelCatalogPage } from './ModelCatalogPage';

const LIST_PATH = 'GET /api/v1/admin/ai/capabilities';
const ME_PATH = 'GET /api/v1/auth/me';

beforeEach(() => setToken('admin-token-catalog', true));
afterEach(() => {
  setToken(null);
  vi.unstubAllGlobals();
});

describe('ModelCatalogPage', () => {
  it('shows the on or off state and the resolution of each capability', async () => {
    stubApi({
      [ME_PATH]: { status: 200, body: ADMIN_ME },
      [LIST_PATH]: {
        status: 200,
        body: {
          uncatalogued: [],
          capabilities: [
            capabilityRow({
              capability: 'generate_video',
              enabled: false,
              resolution: { status: 'CAPABILITY_DISABLED', runnableModelKeys: [] },
            }),
            capabilityRow({
              capability: 'translate',
              modelCount: 2,
              enabledModelCount: 2,
              resolution: { status: 'AMBIGUOUS', runnableModelKeys: ['a', 'b'] },
            }),
            capabilityRow({ capability: 'echo' }),
          ],
        },
      },
    });
    renderRoute('/model-catalog', '/model-catalog', <ModelCatalogPage />);

    const table = await screen.findByRole('table');
    const rowOf = (name: string) =>
      within(table).getByRole('link', { name }).closest('tr') as HTMLElement;

    expect(within(rowOf('generate_video')).getByText('Off')).toBeInTheDocument();
    expect(within(rowOf('generate_video')).getByText('Switched off')).toBeInTheDocument();
    expect(within(rowOf('translate')).getByText('On')).toBeInTheDocument();
    expect(within(rowOf('translate')).getByText('Several runnable models')).toBeInTheDocument();
    expect(within(rowOf('echo')).getByText('Takes no model')).toBeInTheDocument();
  });

  it('names the resolved model beside its status', async () => {
    stubApi({
      [ME_PATH]: { status: 200, body: ADMIN_ME },
      [LIST_PATH]: {
        status: 200,
        body: {
          uncatalogued: [],
          capabilities: [
            capabilityRow({
              capability: 'summarize',
              modelCount: 1,
              enabledModelCount: 1,
              resolution: {
                status: 'RESOLVED',
                modelKey: 'gemini-3.8-flash',
                runnableModelKeys: ['gemini-3.8-flash'],
              },
            }),
          ],
        },
      },
    });
    renderRoute('/model-catalog', '/model-catalog', <ModelCatalogPage />);

    const row = (await screen.findByRole('link', { name: 'summarize' })).closest(
      'tr',
    ) as HTMLElement;

    expect(within(row).getByText('One runnable model')).toBeInTheDocument();
    expect(within(row).getByText('gemini-3.8-flash')).toBeInTheDocument();
  });
});
