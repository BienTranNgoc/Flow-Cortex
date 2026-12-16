import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { Toast } from './Toast';

describe('Toast', () => {
  afterEach(() => {
    vi.useRealTimers();
  });

  it('renders single-detail items as compact horizontal chips', () => {
    const onDismiss = vi.fn();
    render(
      <Toast
        tone="error"
        summary="Missing required fields"
        items={[{ detail: 'Product name' }, { detail: 'Description' }, { detail: 'Product photo' }]}
        dismissLabel="Dismiss"
        onDismiss={onDismiss}
      />,
    );

    expect(screen.getByRole('alert')).toHaveTextContent('Missing required fields');
    expect(screen.getByText('Product name').className).toContain('app-toast-chip');
    expect(screen.getByText('Description')).toBeInTheDocument();
    expect(screen.getByText('Product photo')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Dismiss' }));
    expect(onDismiss).toHaveBeenCalledTimes(1);
  });

  it('renders labeled items as stacked filename + detail rows', () => {
    render(
      <Toast
        tone="warning"
        summary="Added 2 photo(s). Skipped 1 file(s):"
        items={[{ label: 'extra.png', detail: 'exceeds the maximum of 3 photo(s)' }]}
        dismissLabel="Dismiss"
      />,
    );

    const name = screen.getByText('extra.png');
    expect(name).toHaveAttribute('title', 'extra.png');
    expect(screen.getByText('exceeds the maximum of 3 photo(s)')).toBeInTheDocument();
  });

  it('auto-dismisses after autoDismissMs and pauses while hovered', () => {
    vi.useFakeTimers();
    const onDismiss = vi.fn();
    render(
      <Toast
        tone="error"
        summary="Missing required fields"
        dismissLabel="Dismiss"
        autoDismissMs={3000}
        onDismiss={onDismiss}
      />,
    );

    const toast = screen.getByRole('alert');
    fireEvent.mouseEnter(toast);
    act(() => {
      vi.advanceTimersByTime(5000);
    });
    expect(onDismiss).not.toHaveBeenCalled();

    fireEvent.mouseLeave(toast);
    act(() => {
      vi.advanceTimersByTime(3000);
    });
    expect(onDismiss).toHaveBeenCalledTimes(1);
  });
});
