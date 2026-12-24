import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { Button } from '../Button';
import { EmptyState, ErrorState } from '../StateView';

describe('EmptyState and ErrorState', () => {
  it('EmptyState renders on a neutral surface without alert role and shows optional slots', () => {
    render(
      <EmptyState
        illustration={<span data-testid="empty-art">○</span>}
        title="No runs yet"
        description="Start a workflow to see execution history here."
        action={<Button>New run</Button>}
      />,
    );

    expect(screen.queryByRole('alert')).toBeNull();
    const heading = screen.getByRole('heading', { name: 'No runs yet' });
    const container = heading.parentElement;
    expect(container).toHaveClass('bg-paper-2');
    expect(screen.getByTestId('empty-art').parentElement).toHaveAttribute('aria-hidden', 'true');
    expect(screen.getByText('Start a workflow to see execution history here.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'New run' })).toBeInTheDocument();
  });

  it('ErrorState renders role="alert" on red-soft surface with retry callback', () => {
    const onRetry = vi.fn();
    render(
      <ErrorState
        title="Failed to load jobs"
        message="The server returned 503."
        retryLabel="Try again"
        onRetry={onRetry}
      />,
    );

    const alert = screen.getByRole('alert');
    expect(alert).toHaveClass('bg-red-soft', 'text-red');
    expect(screen.getByRole('heading', { name: 'Failed to load jobs' })).toBeInTheDocument();
    expect(screen.getByText('The server returned 503.')).toBeInTheDocument();

    const retryBtn = screen.getByRole('button', { name: 'Try again' });
    fireEvent.click(retryBtn);
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it('ErrorState omits retry button when onRetry is not provided', () => {
    render(<ErrorState title="Permission denied" message="Contact an administrator." />);

    expect(screen.getByRole('alert')).toBeInTheDocument();
    expect(screen.queryByRole('button')).toBeNull();
  });
});
