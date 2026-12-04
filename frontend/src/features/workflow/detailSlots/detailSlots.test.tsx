import { setToken, type WorkflowResponse } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import { renderRoute, settled, stubApi } from '../../../test/fakeApi';
import { WorkflowDetailPage } from '../WorkflowDetailPage';
import type { WorkflowSlotProps } from './slotProps';

vi.mock('./WorkflowHeaderActions', () => ({
  WorkflowHeaderActions: ({ workflow, productVideo }: WorkflowSlotProps) => (
    <span data-testid="header-slot">{`${workflow.id}|${productVideo}`}</span>
  ),
}));
vi.mock('./WorkflowAfterStart', () => ({
  WorkflowAfterStart: ({ workflow, productVideo }: WorkflowSlotProps) => (
    <span data-testid="after-start-slot">{`${workflow.id}|${productVideo}`}</span>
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
  owned: false,
  startInput: 'text',
  steps: [{ id: 'ws1', stepOrder: 1, name: 'Echo', type: 'echo', mode: 'inline' }],
};

async function renderPage(productVideoWorkflowId: string) {
  stubApi({
    'GET /api/v1/workflows/w1': { status: 200, body: ECHO },
    'GET /api/v1/capabilities': {
      status: 200,
      body: { mediaEnabled: true, productVideoEnabled: true, productVideoWorkflowId },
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
    'mounts the header and after-start slots (capabilities name %s: productVideo=%s)',
    async (capabilityId, productVideo) => {
      await renderPage(capabilityId);

      const header = await screen.findByTestId('header-slot');
      const heading = screen.getByRole('heading', { level: 1 }).closest('.page-heading');
      expect(heading).not.toBeNull();
      expect(within(heading as HTMLElement).getByTestId('header-slot')).toBe(header);
      expect(header).toHaveTextContent(`w1|${productVideo}`);

      const afterStart = screen.getByTestId('after-start-slot');
      expect(afterStart).toHaveTextContent(`w1|${productVideo}`);
      const startForm = screen.getByRole('form');
      expect(
        startForm.compareDocumentPosition(afterStart) & Node.DOCUMENT_POSITION_FOLLOWING,
      ).toBeTruthy();
    },
  );
});
