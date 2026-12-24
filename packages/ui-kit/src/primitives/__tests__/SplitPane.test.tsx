import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { SplitPane, type SplitPanePanel } from '../SplitPane';

const TWO_PANELS: readonly [SplitPanePanel, SplitPanePanel] = [
  {
    id: 'sidebar',
    label: 'Outline',
    content: <div>Outline content</div>,
    minSize: 20,
    maxSize: 60,
    collapsible: true,
  },
  {
    id: 'editor',
    label: 'Editor',
    content: <div>Editor content</div>,
    minSize: 30,
  },
];

const THREE_PANELS: readonly [SplitPanePanel, SplitPanePanel, SplitPanePanel] = [
  { id: 'nav', label: 'Files', content: <div>Files list</div>, minSize: 15, collapsible: true },
  { id: 'main', label: 'Canvas', content: <div>Canvas body</div>, minSize: 30 },
  { id: 'inspector', label: 'Inspector', content: <div>Inspector body</div>, minSize: 15, collapsible: true },
];

describe('SplitPane', () => {
  it('renders 2 or 3 panes with independent min-h-0 min-w-0 overflow-y-auto scrolling', () => {
    const { rerender } = render(
      <SplitPane
        panels={TWO_PANELS}
        defaultSizes={[35, 65]}
        resizeLabel={(l, r) => `Resize ${String(l.label)} and ${String(r.label)}`}
        collapseLabel={(p) => `Collapse ${String(p.label)}`}
        expandLabel={(p) => `Expand ${String(p.label)}`}
        mobileTabsLabel="Workspace panes"
      />,
    );

    const panes2 = document.querySelectorAll('[data-split-pane]');
    expect(panes2).toHaveLength(2);
    for (const pane of panes2) {
      expect(pane).toHaveClass('min-h-0', 'min-w-0', 'overflow-y-auto');
    }
    expect(screen.getAllByRole('separator')).toHaveLength(1);

    rerender(
      <SplitPane
        panels={THREE_PANELS}
        defaultSizes={[25, 50, 25]}
        resizeLabel={(l, r) => `Resize ${String(l.label)} and ${String(r.label)}`}
        collapseLabel={(p) => `Collapse ${String(p.label)}`}
        expandLabel={(p) => `Expand ${String(p.label)}`}
        mobileTabsLabel="Workspace panes"
      />,
    );

    const panes3 = document.querySelectorAll('[data-split-pane]');
    expect(panes3).toHaveLength(3);
    for (const pane of panes3) {
      expect(pane).toHaveClass('min-h-0', 'min-w-0', 'overflow-y-auto');
    }
    expect(screen.getAllByRole('separator')).toHaveLength(2);
  });

  it('resizes panes with keyboard ArrowRight, ArrowLeft, Home, and End bounded by [minSize, maxSize]', () => {
    const onSizesChange = vi.fn();
    render(
      <SplitPane
        panels={TWO_PANELS}
        defaultSizes={[30, 70]}
        step={10}
        onSizesChange={onSizesChange}
        resizeLabel={(l, r) => `Resize ${String(l.label)} and ${String(r.label)}`}
        collapseLabel={(p) => `Collapse ${String(p.label)}`}
        expandLabel={(p) => `Expand ${String(p.label)}`}
      />,
    );

    const separator = screen.getByRole('separator', { name: 'Resize Outline and Editor' });
    expect(separator).toHaveAttribute('aria-orientation', 'vertical');
    expect(separator).toHaveAttribute('aria-valuenow', '30');
    expect(separator).toHaveAttribute('aria-valuemin', '20');
    expect(separator).toHaveAttribute('aria-valuemax', '60');

    separator.focus();
    fireEvent.keyDown(separator, { key: 'ArrowRight' });
    expect(separator).toHaveAttribute('aria-valuenow', '40');
    expect(onSizesChange).toHaveBeenLastCalledWith([40, 60]);

    fireEvent.keyDown(separator, { key: 'End' });
    expect(separator).toHaveAttribute('aria-valuenow', '60');

    fireEvent.keyDown(separator, { key: 'ArrowRight' });
    expect(separator).toHaveAttribute('aria-valuenow', '60');

    fireEvent.keyDown(separator, { key: 'Home' });
    expect(separator).toHaveAttribute('aria-valuenow', '20');

    fireEvent.keyDown(separator, { key: 'ArrowLeft' });
    expect(separator).toHaveAttribute('aria-valuenow', '20');
  });

  it('resizes panes via pointer drag within configured bounds', () => {
    const onSizesChange = vi.fn();
    const { container } = render(
      <SplitPane
        panels={TWO_PANELS}
        defaultSizes={[40, 60]}
        onSizesChange={onSizesChange}
        resizeLabel={(l, r) => `Resize ${String(l.label)} and ${String(r.label)}`}
      />,
    );

    const desktopSplit = container.querySelector('[data-split-desktop]') as HTMLElement;
    vi.spyOn(desktopSplit, 'getBoundingClientRect').mockReturnValue({
      x: 0,
      y: 0,
      top: 0,
      left: 0,
      right: 1000,
      bottom: 600,
      width: 1000,
      height: 600,
      toJSON: () => ({}),
    });

    const separator = screen.getByRole('separator', { name: 'Resize Outline and Editor' });
    fireEvent.mouseDown(separator, { clientX: 400 });
    fireEvent.mouseMove(window, { clientX: 500 });
    fireEvent.mouseUp(window);

    expect(separator).toHaveAttribute('aria-valuenow', '50');
    expect(onSizesChange).toHaveBeenLastCalledWith([50, 50]);
  });

  it('collapses a collapsible pane and restores its prior width on expand', () => {
    render(
      <SplitPane
        panels={TWO_PANELS}
        defaultSizes={[35, 65]}
        resizeLabel={(l, r) => `Resize ${String(l.label)} and ${String(r.label)}`}
        collapseLabel={(p) => `Collapse ${String(p.label)}`}
        expandLabel={(p) => `Expand ${String(p.label)}`}
      />,
    );

    const collapseBtn = screen.getByRole('button', { name: 'Collapse Outline' });
    expect(collapseBtn).toHaveAttribute('aria-expanded', 'true');

    fireEvent.click(collapseBtn);
    const expandBtn = screen.getByRole('button', { name: 'Expand Outline' });
    expect(expandBtn).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getByRole('separator')).toHaveAttribute('aria-valuenow', '0');

    fireEvent.click(expandBtn);
    expect(screen.getByRole('button', { name: 'Collapse Outline' })).toHaveAttribute(
      'aria-expanded',
      'true',
    );
    expect(screen.getByRole('separator')).toHaveAttribute('aria-valuenow', '35');
  });

  it('provides <1024px mobile fallback in tabs or stacked mode', () => {
    const { container, rerender } = render(
      <SplitPane
        panels={TWO_PANELS}
        mobileMode="tabs"
        mobileTabsLabel="Mobile panes"
      />,
    );

    const desktopSplit = container.querySelector('[data-split-desktop]');
    expect(desktopSplit).toHaveClass('hidden', 'lg:flex');

    const tablist = screen.getByRole('tablist', { name: 'Mobile panes' });
    expect(tablist.closest('[data-split-mobile]')).toHaveClass('lg:hidden');

    rerender(<SplitPane panels={TWO_PANELS} mobileMode="stack" />);
    const mobileStack = container.querySelector('[data-split-mobile]');
    expect(mobileStack).toHaveClass('flex-col', 'lg:hidden');
  });
});
