import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import { Toaster, toast } from '../Toast';

describe('Toast', () => {
  afterEach(() => {
    act(() => {
      toast.dismiss();
    });
  });

  it('mounts Toaster at --z-toast and dispatches info, ok, warn, and err helpers', async () => {
    render(<Toaster containerAriaLabel="Notifications" />);

    act(() => {
      toast.info('Info notice');
      toast.ok('Saved successfully');
      toast.warn('Quota nearly full');
    });

    expect(await screen.findByText('Quota nearly full')).toBeInTheDocument();
    expect(screen.getByText('Info notice')).toBeInTheDocument();
    expect(screen.getByText('Saved successfully')).toBeInTheDocument();

    const list = document.querySelector('[data-sonner-toaster]');
    expect(list).not.toBeNull();
    expect(list).toHaveClass('z-[var(--z-toast)]');
    expect((list as HTMLElement).style.zIndex).toBe('var(--z-toast)');

    act(() => {
      toast.err('Request failed');
    });
    expect(await screen.findByText('Request failed')).toBeInTheDocument();
  });

  it('enforces visibleToasts={3} by default', async () => {
    render(<Toaster />);

    act(() => {
      toast.info('Toast 1');
      toast.ok('Toast 2');
      toast.warn('Toast 3');
      toast.err('Toast 4');
    });

    expect(await screen.findByText('Toast 4')).toBeInTheDocument();
    const visible = document.querySelectorAll('[data-sonner-toast][data-visible="true"]');
    const hidden = document.querySelectorAll('[data-sonner-toast][data-visible="false"]');
    expect(visible).toHaveLength(3);
    expect(hidden).toHaveLength(1);
  });

  it('maps each helper to its semantic Sonner toast type and supports dismiss', async () => {
    render(<Toaster />);

    let errId: string | number = '';
    act(() => {
      toast.info('One');
      toast.ok('Two');
      errId = toast.err('Three');
    });

    expect(await screen.findByText('Three')).toBeInTheDocument();
    expect(document.querySelector('[data-sonner-toast][data-type="info"]')).not.toBeNull();
    expect(document.querySelector('[data-sonner-toast][data-type="success"]')).not.toBeNull();
    expect(document.querySelector('[data-sonner-toast][data-type="error"]')).not.toBeNull();

    act(() => {
      toast.dismiss(errId);
    });

    await waitFor(() => {
      expect(screen.queryByText('Three')).toBeNull();
    });
  });

  it('renders a hover-revealed close button by default and dismisses on click', async () => {
    render(<Toaster />);

    act(() => {
      toast.err('Closable notice');
    });

    expect(await screen.findByText('Closable notice')).toBeInTheDocument();
    const closeBtn = document.querySelector<HTMLButtonElement>('[data-close-button="true"]');
    expect(closeBtn).not.toBeNull();
    expect(closeBtn).toHaveClass('opacity-0', 'group-hover:opacity-100', 'order-last');

    fireEvent.click(closeBtn!);

    await waitFor(() => {
      expect(screen.queryByText('Closable notice')).toBeNull();
    });
  });
});
