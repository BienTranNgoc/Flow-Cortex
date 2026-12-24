import * as React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { Button } from '../Button';
import { Dialog, Drawer } from '../Dialog';

describe('Dialog', () => {
  it.each([
    ['sm', 'max-w-[440px]'],
    ['md', 'max-w-[560px]'],
    ['lg', 'max-w-[720px]'],
  ] as const)('renders %s size at --z-modal with flat scrim, sticky header/footer, and scrollable body', (size, widthClass) => {
    render(
      <Dialog
        open
        size={size}
        title="Confirm workflow"
        description="Review inputs before launching."
        closeLabel="Close dialog"
        footer={<Button>Run now</Button>}
      >
        <p>Scrollable content body</p>
      </Dialog>,
    );

    const dialog = screen.getByRole('dialog', { name: 'Confirm workflow' });
    expect(dialog).toHaveClass(widthClass, 'bg-paper-2');
    expect(dialog.className).not.toMatch(/backdrop-blur|bg-gradient/);

    const modalLayer = dialog.closest('[class*="z-[var(--z-modal)]"]');
    expect(modalLayer).not.toBeNull();

    const backdrop = document.querySelector('[class*="bg-scrim"]');
    expect(backdrop).not.toBeNull();
    expect(backdrop?.className).not.toMatch(/backdrop-blur|blur-|bg-gradient/);

    const header = screen.getByRole('heading', { name: 'Confirm workflow' }).closest('header');
    expect(header).toHaveClass('sticky', 'top-0');

    const body = screen.getByText('Scrollable content body').parentElement;
    expect(body).toHaveClass('min-h-0', 'overflow-y-auto');

    const footer = screen.getByRole('button', { name: 'Run now' }).closest('footer');
    expect(footer).toHaveClass('sticky', 'bottom-0');
  });

  it('blocks Escape and backdrop dismissal when busy={true} and disables close button', () => {
    const onOpenChange = vi.fn();
    render(
      <Dialog
        open
        busy
        title="Saving changes"
        closeLabel="Close dialog"
        onOpenChange={onOpenChange}
      >
        <p>Working...</p>
      </Dialog>,
    );

    const dialog = screen.getByRole('dialog', { name: 'Saving changes' });
    const closeBtn = screen.getByRole('button', { name: 'Close dialog' });
    expect(closeBtn).toBeDisabled();

    fireEvent.keyDown(dialog, { key: 'Escape' });
    const backdrop = document.querySelector('[class*="bg-scrim"]');
    if (backdrop) {
      fireEvent.pointerDown(backdrop);
      fireEvent.click(backdrop);
    }

    expect(onOpenChange).not.toHaveBeenCalledWith(false);
    expect(screen.getByRole('dialog', { name: 'Saving changes' })).toBeInTheDocument();
  });

  it('closes on Escape when not busy and restores focus to invoking trigger', async () => {
    function DialogHarness() {
      const [open, setOpen] = React.useState(false);
      return (
        <Dialog
          open={open}
          onOpenChange={setOpen}
          trigger={<button type="button">Open modal</button>}
          title="Settings"
          closeLabel="Close"
        >
          <p>Dialog content</p>
        </Dialog>
      );
    }

    render(<DialogHarness />);

    const trigger = screen.getByRole('button', { name: 'Open modal' });
    trigger.focus();
    fireEvent.click(trigger);

    const dialog = screen.getByRole('dialog', { name: 'Settings' });
    expect(dialog).toBeInTheDocument();

    fireEvent.keyDown(dialog, { key: 'Escape' });
    expect(screen.queryByRole('dialog')).toBeNull();
    await waitFor(() => {
      expect(trigger).toHaveFocus();
    });
  });
});

describe('Drawer', () => {
  it.each([
    ['sm', 'max-w-[420px]'],
    ['md', 'max-w-[560px]'],
    ['lg', 'max-w-[680px]'],
  ] as const)('renders right slide-over %s size at --z-drawer with flat scrim', (size, widthClass) => {
    render(
      <Drawer
        open
        size={size}
        title="Run inspector"
        closeLabel="Close drawer"
        footer={<Button variant="secondary">Done</Button>}
      >
        <p>Inspector details</p>
      </Drawer>,
    );

    const drawer = screen.getByRole('dialog', { name: 'Run inspector' });
    expect(drawer).toHaveClass(widthClass, 'bg-paper-2');

    const viewport = drawer.closest('[class*="z-[var(--z-drawer)]"]');
    expect(viewport).not.toBeNull();
    expect(viewport).toHaveClass('justify-end');

    const backdrop = document.querySelector('[class*="bg-scrim"]');
    expect(backdrop).not.toBeNull();
    expect(backdrop?.className).not.toMatch(/backdrop-blur|blur-|bg-gradient/);
  });

  it('blocks Escape dismissal when busy={true}', () => {
    const onOpenChange = vi.fn();
    render(
      <Drawer
        open
        busy
        title="Exporting report"
        closeLabel="Close drawer"
        onOpenChange={onOpenChange}
      >
        <p>Generating PDF...</p>
      </Drawer>,
    );

    const drawer = screen.getByRole('dialog', { name: 'Exporting report' });
    fireEvent.keyDown(drawer, { key: 'Escape' });

    expect(onOpenChange).not.toHaveBeenCalledWith(false);
    expect(screen.getByRole('dialog', { name: 'Exporting report' })).toBeInTheDocument();
  });
});
