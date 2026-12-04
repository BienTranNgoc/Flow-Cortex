import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import i18n from '../../lib/i18n';
import { stubApi } from '../../test/fakeApi';
import { BookmarkButton } from './BookmarkButton';

function renderButton(bookmarked = false) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <BookmarkButton workflowId="w1" name="Echo" bookmarked={bookmarked} />
    </QueryClientProvider>,
  );
}

describe('BookmarkButton', () => {
  it('names the toggle after the workflow and reflects the saved state in aria-pressed', () => {
    renderButton(true);

    expect(screen.getByRole('button', { name: 'Remove Echo from saved' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
  });

  it('rolls back and shows the alert when the request fails with 500', async () => {
    const user = userEvent.setup();
    stubApi({ 'PUT /api/v1/workflows/w1/bookmark': { status: 500, body: { status: 500 } } });
    renderButton(false);

    await user.click(screen.getByRole('button', { name: 'Save Echo' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Could not save this workflow. Try again.');
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Save Echo' })).toHaveAttribute('aria-pressed', 'false'),
    );
  });

  it('says the workflow is gone when the server answers 404', async () => {
    const user = userEvent.setup();
    stubApi({
      'PUT /api/v1/workflows/w1/bookmark': { status: 404, body: { status: 404, detail: 'Workflow not found' } },
    });
    renderButton(false);

    await user.click(screen.getByRole('button', { name: 'Save Echo' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('This workflow is no longer available.');
  });

  it('is named in Vietnamese after the language switch', async () => {
    await i18n.changeLanguage('vi');
    const { unmount } = renderButton(false);
    try {
      expect(screen.getByRole('button', { name: 'Lưu Echo' })).toBeInTheDocument();
    } finally {
      // Unmount first: switching the language back would re-render the mounted button outside act.
      unmount();
      await i18n.changeLanguage('en');
    }
  });
});
