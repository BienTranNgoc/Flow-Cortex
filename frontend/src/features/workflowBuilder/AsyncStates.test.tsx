import { screen } from '@testing-library/react';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { stubBuilderApi } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

describe('asynchronous regions of the builder', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  const open = () =>
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);

  it('renders a busy region with a Skeleton and the hidden loading text while readiness is pending', async () => {
    stubBuilderApi({
      steps: [{ id: 'a', type: 'echo', name: 'A' }],
      override: (call) =>
        call.path === '/api/v1/workflows/w1/readiness' ? new Promise(() => undefined) : undefined,
    });
    open();

    const label = await screen.findByText('Checking if the workflow can run');
    const region = label.closest('[aria-busy="true"]');
    expect(region).not.toBeNull();
    expect(label).toHaveClass('visually-hidden');
    expect(region?.querySelector('.skeleton, [class*="skeleton"]')).not.toBeNull();
  });

  it('renders an error block with Retry and no "Members run version" text when the diff fails', async () => {
    stubBuilderApi({
      steps: [{ id: 'a', type: 'echo', name: 'A' }],
      status: 'published',
      visibility: 'public',
      publishedVersionId: 'v2',
      override: (call) =>
        call.path === '/api/v1/workflows/w1/diff'
          ? { status: 500, body: { status: 500 } }
          : undefined,
    });
    open();

    expect(
      await screen.findByText('Could not compare your draft with the saved version'),
    ).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: 'Retry' }).length).toBeGreaterThan(0);
    expect(screen.queryByText(/Members run version/)).toBeNull();
  });
});
