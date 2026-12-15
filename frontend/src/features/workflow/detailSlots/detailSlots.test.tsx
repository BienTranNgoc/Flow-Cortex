import { setToken, type WorkflowResponse } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import { renderRoute, settled, stubApi } from '../../../test/fakeApi';
import { WorkflowDetailPage } from '../WorkflowDetailPage';
import type { WorkflowSlotProps } from './slotProps';

vi.mock('./WorkflowHeaderActions', () => ({
  WorkflowHeaderActions: ({ workflow, adVideo }: WorkflowSlotProps) => (
    <span data-testid="header-slot">{`${workflow.id}|${adVideo}`}</span>
  ),
}));
vi.mock('./WorkflowAfterStart', () => ({
  WorkflowAfterStart: ({ workflow, adVideo }: WorkflowSlotProps) => (
    <span data-testid="after-start-slot">{`${workflow.id}|${adVideo}`}</span>
  ),
}));

const ECHO: WorkflowResponse = {
  id: 'w1',
  name: 'Echo Demo',
  visibility: 'public',
  available: true,
  allowFork: false,
  generateInsight: false,
  owned: false,
  bookmarked: false,
  forkCount: 0,
  startInput: 'text',
  steps: [{ id: 'ws1', stepOrder: 1, name: 'Echo', type: 'echo', mode: 'inline' }],
};

async function renderPage(adVideoWorkflowId: string) {
  stubApi({
    'GET /api/v1/workflows/w1': { status: 200, body: ECHO },
    'GET /api/v1/capabilities': {
      status: 200,
      body: { mediaEnabled: true, adVideoEnabled: true, adVideoWorkflowId },
    },
  });
  const { queryClient } = renderRoute('/workflows/:id', '/workflows/w1', <WorkflowDetailPage />);
  await settled(queryClient);
}

describe('WorkflowDetailPage slots', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it.each([
    ['pv', false],
    ['w1', true],
  ])(
    'mounts the expected slots (capabilities name %s: adVideo=%s)',
    async (capabilityId, adVideo) => {
      await renderPage(capabilityId);

      const heading = (await screen.findByRole('heading', { level: 1 })).closest('.page-heading');
      expect(heading).not.toBeNull();
      if (adVideo) {
        expect(screen.queryByTestId('header-slot')).not.toBeInTheDocument();
      } else {
        const header = screen.getByTestId('header-slot');
        expect(within(heading as HTMLElement).getByTestId('header-slot')).toBe(header);
        expect(header).toHaveTextContent(`w1|${adVideo}`);
      }

      const afterStart = screen.getByTestId('after-start-slot');
      expect(afterStart).toHaveTextContent(`w1|${adVideo}`);
      const startRegion = adVideo
        ? screen.getByRole('region', { name: 'Choose an ad video format' })
        : screen.getByRole('form');
      expect(
        startRegion.compareDocumentPosition(afterStart) & Node.DOCUMENT_POSITION_FOLLOWING,
      ).toBeTruthy();
    },
  );
});
