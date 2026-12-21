import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { ConfirmDialog } from './ConfirmDialog';
import { PasswordRevealButton } from './PasswordRevealButton';

describe('PasswordRevealButton', () => {
  it('toggles accessible label and aria-pressed', () => {
    const onToggle = vi.fn();
    const { rerender } = render(
      <PasswordRevealButton
        revealed={false}
        onToggle={onToggle}
        showLabel="Show password"
        hideLabel="Hide password"
      />,
    );

    const btn = screen.getByRole('button', { name: 'Show password' });
    expect(btn).toHaveAttribute('aria-pressed', 'false');
    fireEvent.click(btn);
    expect(onToggle).toHaveBeenCalledTimes(1);

    rerender(
      <PasswordRevealButton
        revealed={true}
        onToggle={onToggle}
        showLabel="Show password"
        hideLabel="Hide password"
      />,
    );
    const hideBtn = screen.getByRole('button', { name: 'Hide password' });
    expect(hideBtn).toHaveAttribute('aria-pressed', 'true');
  });
});

describe('ConfirmDialog', () => {
  it('invokes onConfirm and onCancel when clicked', () => {
    const onConfirm = vi.fn();
    const onCancel = vi.fn();
    render(
      <ConfirmDialog
        open={true}
        title="Sign out?"
        description="Your session will end."
        confirmLabel="Sign out"
        cancelLabel="Cancel"
        tone="danger"
        onConfirm={onConfirm}
        onCancel={onCancel}
      />,
    );

    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(onCancel).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByRole('button', { name: 'Sign out' }));
    expect(onConfirm).toHaveBeenCalledTimes(1);
  });

  it('opens and closes cleanly when HTMLDialogElement.prototype.close is absent', () => {
    const props = {
      title: 'Sign out?',
      description: 'Your session will end.',
      confirmLabel: 'Sign out',
      cancelLabel: 'Cancel',
      onConfirm: vi.fn(),
      onCancel: vi.fn(),
    };
    const { container, rerender } = render(<ConfirmDialog {...props} open={true} />);
    const dialog = container.querySelector('dialog');
    expect(dialog).toHaveAttribute('open');

    rerender(<ConfirmDialog {...props} open={false} />);
    expect(dialog).not.toHaveAttribute('open');
  });
});
