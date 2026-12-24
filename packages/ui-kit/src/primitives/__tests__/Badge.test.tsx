import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { Badge, StatusPill, type BadgeTone } from '../Badge';

const TONE_CLASSES: readonly [BadgeTone, string, string][] = [
  ['neutral', 'bg-paper-3', 'text-ink-3'],
  ['primary', 'bg-primary-soft', 'text-primary-ink'],
  ['ok', 'bg-green-soft', 'text-green'],
  ['warn', 'bg-warning-soft', 'text-warning'],
  ['err', 'bg-red-soft', 'text-red'],
  ['info', 'bg-blue-soft', 'text-blue'],
];

describe('Badge and StatusPill', () => {
  it.each(TONE_CLASSES)('Badge applies %s tone semantic classes', (tone, bgClass, textClass) => {
    render(<Badge tone={tone}>Tone {tone}</Badge>);
    const el = screen.getByText(`Tone ${tone}`);
    expect(el).toHaveClass(bgClass, textClass);
    expect(el.querySelector('[data-slot="dot"]')).toBeNull();
  });

  it('Badge renders optional leading dot and icon alongside visible text', () => {
    render(
      <Badge tone="ok" dot icon={<span data-testid="badge-icon">✓</span>}>
        Healthy
      </Badge>,
    );

    const el = screen.getByText('Healthy');
    const dot = el.querySelector('[data-slot="dot"]');
    expect(dot).not.toBeNull();
    expect(dot).toHaveAttribute('aria-hidden', 'true');
    expect(screen.getByTestId('badge-icon')).toBeInTheDocument();
  });

  it.each(TONE_CLASSES)(
    'StatusPill applies %s tone semantic classes with pill radius and dot by default',
    (tone, bgClass, textClass) => {
      render(<StatusPill tone={tone}>Status {tone}</StatusPill>);
      const el = screen.getByText(`Status ${tone}`);
      expect(el).toHaveClass(bgClass, textClass, 'rounded-[var(--radius-full)]');
      expect(el.querySelector('[data-slot="dot"]')).not.toBeNull();
    },
  );

  it('StatusPill allows hiding the dot while preserving text', () => {
    render(
      <StatusPill tone="warn" dot={false}>
        Pending
      </StatusPill>,
    );
    const el = screen.getByText('Pending');
    expect(el.querySelector('[data-slot="dot"]')).toBeNull();
  });
});
