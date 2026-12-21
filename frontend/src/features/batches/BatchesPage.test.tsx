import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type FakeReply, type Handler } from '../../test/fakeApi';
import { BatchesPage } from './BatchesPage';
import { LIST_URL, batch, pageOf, requestedUrls } from './batchesFixtures';

function renderPage(url = '/runs/batches', extra: Record<string, Handler> = {}) {
  stubApi({ [`GET ${LIST_URL}`]: pageOf([batch()]), ...extra });
  return renderRoute('/runs/batches', url, <BatchesPage />);
}

function listUrls() {
  return requestedUrls().filter((url) => url.startsWith(LIST_URL));
}

describe('BatchesPage', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('asks for the workflow of the page URL, 20 per page, and shows each batch with its progress', async () => {
    renderPage('/runs/batches?workflowId=w1');

    const link = await screen.findByRole('link', { name: 'Open November leads' });

    expect(link).toHaveAttribute('href', '/runs/batches/b1');
    expect(listUrls()).toEqual(['/api/v1/batches?workflowId=w1&page=0&size=20']);
    const row = link.closest('li') as HTMLElement;
    expect(within(row).getByText('Running')).toBeInTheDocument();
    expect(within(row).getByText('3 of 10 completed')).toBeInTheDocument();
    expect(within(row).getByText('Workflow: Echo')).toBeInTheDocument();
    const progress = within(row).getByRole('progressbar', { name: 'Rows completed' });
    expect(progress).toHaveAttribute('value', '3');
    expect(progress).toHaveAttribute('max', '10');
    expect(progress).toHaveAttribute('aria-valuetext', '3 of 10 completed');
    expect(screen.getByRole('link', { name: 'Batches' })).toHaveAttribute('aria-current', 'page');
  });

  it('offers the five batch statuses, never "failed", and sends the picked one', async () => {
    renderPage();
    const user = userEvent.setup();
    const select = await screen.findByLabelText('Status');

    const options = within(select).getAllByRole('option').map((option) => option.getAttribute('value'));
    expect(options).toEqual(['all', 'running', 'paused', 'completed', 'completed_with_errors', 'cancelled']);
    expect(options).not.toContain('failed');

    await user.selectOptions(select, 'completed_with_errors');

    await waitFor(() =>
      expect(listUrls().at(-1)).toBe('/api/v1/batches?status=completed_with_errors&page=0&size=20'),
    );
  });

  it('shows a Skeleton in a busy region while the list loads', () => {
    const { container } = renderPage('/runs/batches', {
      [`GET ${LIST_URL}`]: () => new Promise<FakeReply>(() => {}),
    });

    expect(container.querySelector('[aria-busy="true"]')).toHaveTextContent('Loading your batches');
    expect(screen.queryByRole('list')).not.toBeInTheDocument();
  });

  it('shows an error block with Retry that reads the list again', async () => {
    let reads = 0;
    renderPage('/runs/batches', {
      [`GET ${LIST_URL}`]: () => {
        reads += 1;
        return reads === 1 ? { status: 500, body: { status: 500, detail: 'boom' } } : pageOf([batch()]);
      },
    });
    const user = userEvent.setup();

    expect(await screen.findByText('Something went wrong. Try again.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('link', { name: 'Open November leads' })).toBeInTheDocument();
    expect(reads).toBe(2);
  });

  it('shows "You have not run a batch yet." when the member has no batch', async () => {
    renderPage('/runs/batches', { [`GET ${LIST_URL}`]: pageOf([]) });

    expect(await screen.findByText('You have not run a batch yet.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Browse workflows' })).toHaveAttribute('href', '/workflows');
  });

  it('shows the filtered empty block with a link to the unfiltered list for a workflow with no batch', async () => {
    renderPage('/runs/batches?workflowId=W', { [`GET ${LIST_URL}`]: pageOf([]) });

    expect(await screen.findByText('No batches for this workflow.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Show all batches' })).toHaveAttribute('href', '/runs/batches');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('pages 20 at a time and reads the next page on "Next page"', async () => {
    renderPage('/runs/batches', { [`GET ${LIST_URL}`]: pageOf([batch()], 45) });
    const user = userEvent.setup();

    expect(await screen.findByText('Page 1 of 3')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Next page' }));

    await waitFor(() => expect(listUrls().at(-1)).toBe('/api/v1/batches?page=1&size=20'));
  });
});
