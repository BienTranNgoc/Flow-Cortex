import { useState } from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { Tabs, type TabItem } from './Tabs';

type Source = 'popular' | 'recent' | 'shared' | 'saved';

const ITEMS: readonly TabItem<Source>[] = [
  { value: 'popular', label: 'Popular' },
  { value: 'recent', label: 'Recent', count: 2 },
  { value: 'shared', label: 'Shared', disabled: true },
  { value: 'saved', label: 'Saved' },
];

function Templates({
  start = 'popular',
  onChange,
}: Readonly<{ start?: Source; onChange?: (value: Source) => void }>) {
  const [value, setValue] = useState<Source>(start);
  return (
    <Tabs
      label="Templates"
      items={ITEMS}
      value={value}
      onChange={(next) => {
        onChange?.(next);
        setValue(next);
      }}
    >
      {`Content of ${value}`}
    </Tabs>
  );
}

const tab = (name: string) => screen.getByRole('tab', { name });

describe('Tabs', () => {
  it('links the selected tab and the panel to each other', () => {
    render(<Templates />);

    expect(screen.getByRole('tablist', { name: 'Templates' })).toBeInTheDocument();
    const panel = screen.getByRole('tabpanel', { name: 'Popular' });
    expect(panel).toHaveTextContent('Content of popular');
    expect(tab('Popular')).toHaveAttribute('aria-controls', panel.id);
    expect(tab('Popular')).toHaveAttribute('aria-selected', 'true');
    expect(tab('Recent 2')).toHaveAttribute('aria-selected', 'false');
  });

  it('selects on click', () => {
    render(<Templates />);

    fireEvent.click(tab('Recent 2'));

    expect(screen.getByRole('tabpanel', { name: 'Recent 2' })).toHaveTextContent(
      'Content of recent',
    );
  });

  it.each<{ from: Source; fromName: string; key: string; toName: string }>([
    { from: 'popular', fromName: 'Popular', key: 'ArrowRight', toName: 'Recent 2' },
    { from: 'recent', fromName: 'Recent 2', key: 'ArrowRight', toName: 'Saved' },
    { from: 'saved', fromName: 'Saved', key: 'ArrowRight', toName: 'Popular' },
    { from: 'saved', fromName: 'Saved', key: 'ArrowLeft', toName: 'Recent 2' },
    { from: 'popular', fromName: 'Popular', key: 'ArrowLeft', toName: 'Saved' },
    { from: 'saved', fromName: 'Saved', key: 'Home', toName: 'Popular' },
    { from: 'popular', fromName: 'Popular', key: 'End', toName: 'Saved' },
  ])('$key moves from $fromName to $toName', ({ from, fromName, key, toName }) => {
    render(<Templates start={from} />);
    tab(fromName).focus();

    fireEvent.keyDown(tab(fromName), { key });

    expect(tab(toName)).toHaveFocus();
    expect(tab(toName)).toHaveAttribute('aria-selected', 'true');
  });

  it('is a single tab stop that follows the selection', () => {
    render(<Templates />);
    const stops = () =>
      screen
        .getAllByRole('tab')
        .filter((button) => button.tabIndex === 0)
        .map((button) => button.textContent);

    expect(stops()).toEqual(['Popular']);
    fireEvent.click(tab('Saved'));
    expect(stops()).toEqual(['Saved']);
  });

  it('leaves other keys and browser shortcuts alone', () => {
    const onChange = vi.fn();
    render(<Templates onChange={onChange} />);

    expect(fireEvent.keyDown(tab('Popular'), { key: 'ArrowRight', altKey: true })).toBe(true);
    expect(fireEvent.keyDown(tab('Popular'), { key: 'ArrowDown' })).toBe(true);

    expect(onChange).not.toHaveBeenCalled();
  });

  it('keeps a disabled tab out of reach', () => {
    const onChange = vi.fn();
    render(<Templates onChange={onChange} />);

    fireEvent.click(tab('Shared'));

    expect(tab('Shared')).toBeDisabled();
    expect(onChange).not.toHaveBeenCalled();
  });
});
