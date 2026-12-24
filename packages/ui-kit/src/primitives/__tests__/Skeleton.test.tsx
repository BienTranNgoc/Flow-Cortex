import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import {
  Skeleton,
  SkeletonCard,
  SkeletonControl,
  SkeletonLine,
  SkeletonTableRow,
} from '../Skeleton';

describe('Skeleton primitives', () => {
  it('Skeleton exposes status role, aria-busy, sr-only label, and reduced-motion class', () => {
    render(<Skeleton label="Loading avatar" className="h-10 w-10" />);

    const status = screen.getByRole('status');
    expect(status).toHaveAttribute('aria-busy', 'true');
    expect(status).toHaveClass('animate-pulse', 'motion-reduce:animate-none');
    const hiddenLabel = screen.getByText('Loading avatar');
    expect(hiddenLabel).toHaveClass('sr-only');
  });

  it('SkeletonLine renders the requested number of reduced-motion safe bars', () => {
    render(<SkeletonLine lines={3} label="Loading summary" />);

    const status = screen.getByRole('status');
    expect(status).toHaveAttribute('aria-busy', 'true');
    expect(screen.getByText('Loading summary')).toHaveClass('sr-only');
    const bars = status.querySelectorAll('[aria-hidden="true"]');
    expect(bars).toHaveLength(3);
    for (const bar of bars) {
      expect(bar).toHaveClass('animate-pulse', 'motion-reduce:animate-none');
    }
  });

  it('SkeletonCard renders card container with status role and reduced-motion bars', () => {
    render(<SkeletonCard lines={2} label="Loading card" />);

    const status = screen.getByRole('status');
    expect(status).toHaveAttribute('aria-busy', 'true');
    expect(status).toHaveClass('bg-paper-2');
    expect(screen.getByText('Loading card')).toHaveClass('sr-only');
    const bars = status.querySelectorAll('[aria-hidden="true"]');
    expect(bars.length).toBeGreaterThanOrEqual(3);
    for (const bar of bars) {
      expect(bar).toHaveClass('motion-reduce:animate-none');
    }
  });

  it('SkeletonTableRow renders a semantic table row with requested column count', () => {
    render(
      <table>
        <tbody>
          <SkeletonTableRow columns={5} label="Loading table row" />
        </tbody>
      </table>,
    );

    const row = screen.getByRole('status');
    expect(row.tagName).toBe('TR');
    expect(row).toHaveAttribute('aria-busy', 'true');
    expect(screen.getByText('Loading table row')).toHaveClass('sr-only');
    const cells = row.querySelectorAll('td');
    expect(cells).toHaveLength(5);
    for (const cell of cells) {
      const bar = cell.querySelector('[aria-hidden="true"]');
      expect(bar).toHaveClass('animate-pulse', 'motion-reduce:animate-none');
    }
  });

  it.each([
    ['sm', 'h-[var(--control-h-sm)]'],
    ['md', 'h-[var(--control-h)]'],
    ['lg', 'h-[var(--hit-min)]'],
  ] as const)('SkeletonControl applies %s height token class', (size, heightClass) => {
    render(<SkeletonControl size={size} label={`Loading ${size} control`} />);

    const status = screen.getByRole('status');
    expect(status).toHaveAttribute('aria-busy', 'true');
    expect(status).toHaveClass(heightClass, 'animate-pulse', 'motion-reduce:animate-none');
    expect(screen.getByText(`Loading ${size} control`)).toHaveClass('sr-only');
  });
});
