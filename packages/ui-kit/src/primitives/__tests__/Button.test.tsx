import * as React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { Button } from '../Button';

describe('Button', () => {
  it.each([
    ['primary', 'bg-primary', 'text-primary-foreground'],
    ['secondary', 'bg-btn-bg', 'text-ink'],
    ['ghost', 'bg-transparent', 'text-ink-2'],
    ['danger', 'bg-red', 'text-red-foreground'],
  ] as const)('applies %s variant colours and font size', (variant, bgClass, textClass) => {
    render(<Button variant={variant}>Action</Button>);
    const btn = screen.getByRole('button', { name: 'Action' });
    expect(btn).toHaveClass(bgClass, textClass, 'text-[length:var(--fs-md)]', 'active:scale-[0.98]');
  });

  it('applies danger hover token class', () => {
    render(<Button variant="danger">Delete</Button>);
    expect(screen.getByRole('button', { name: 'Delete' })).toHaveClass('hover:bg-red-hover');
  });

  it.each([
    ['sm', 'h-[var(--control-h-sm)]'],
    ['md', 'h-[var(--control-h)]'],
    ['lg', 'h-[var(--hit-min)]'],
    ['icon', 'h-[var(--control-h)]', 'w-[var(--control-h)]'],
  ] as const)('applies %s size token classes', (size, ...expectedClasses) => {
    render(
      <Button size={size} aria-label="Trigger">
        {size === 'icon' ? '×' : 'Label'}
      </Button>,
    );
    const btn = screen.getByRole('button', { name: 'Trigger' });
    for (const cls of expectedClasses) {
      expect(btn).toHaveClass(cls);
    }
  });

  it('preserves layout width, stays focusable, sets aria-busy, and blocks clicks while loading', () => {
    const onClick = vi.fn();
    render(
      <Button loading onClick={onClick}>
        Save changes
      </Button>,
    );

    const btn = screen.getByRole('button', { name: 'Save changes' });
    expect(btn).toHaveAttribute('aria-busy', 'true');
    expect(btn).not.toBeDisabled();

    btn.focus();
    expect(btn).toHaveFocus();

    const labelWrapper = screen.getByText('Save changes');
    expect(labelWrapper).toHaveClass('invisible');

    const spinner = btn.querySelector('svg');
    expect(spinner).not.toBeNull();
    expect(spinner).toHaveClass('motion-reduce:animate-none');
    expect(spinner?.parentElement).toHaveAttribute('aria-hidden', 'true');

    fireEvent.click(btn);
    expect(onClick).not.toHaveBeenCalled();
  });

  it('uses flat disabled styling without opacity dimming and blocks clicks', () => {
    const onClick = vi.fn();
    render(
      <Button disabled onClick={onClick}>
        Disabled action
      </Button>,
    );

    const btn = screen.getByRole('button', { name: 'Disabled action' });
    expect(btn).toBeDisabled();
    expect(btn).toHaveClass('disabled:bg-paper-3', 'disabled:text-ink-4');
    expect(btn.className).not.toMatch(/\bdisabled:opacity-/);

    fireEvent.click(btn);
    expect(onClick).not.toHaveBeenCalled();
  });

  it('supports polymorphic rendering via Base UI render prop without nesting a button inside an anchor', () => {
    render(
      <Button variant="secondary" size="sm" render={<a href="/studio" />}>
        Open studio
      </Button>,
    );

    const anchor = document.querySelector('a[href="/studio"]');
    expect(anchor).not.toBeNull();
    expect(anchor).toHaveTextContent('Open studio');
    expect(anchor).toHaveClass('bg-btn-bg', 'h-[var(--control-h-sm)]');
    expect(anchor?.querySelector('button')).toBeNull();
  });

  it('invokes onClick when idle and forwards ref', () => {
    const onClick = vi.fn();
    const ref = React.createRef<HTMLElement>();
    render(
      <Button ref={ref} onClick={onClick}>
        Submit
      </Button>,
    );

    const btn = screen.getByRole('button', { name: 'Submit' });
    expect(ref.current).toBe(btn);
    fireEvent.click(btn);
    expect(onClick).toHaveBeenCalledTimes(1);
  });
});
