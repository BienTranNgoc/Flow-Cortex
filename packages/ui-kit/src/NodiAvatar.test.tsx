import { render } from '@testing-library/react';
import { NodiAvatar, type NodiAvatarMood } from './NodiAvatar';

const MOODS: readonly NodiAvatarMood[] = ['idle', 'thinking', 'happy', 'error'];

describe('NodiAvatar', () => {
  it('renders a 64x64 idle svg by default and supports custom size and className', () => {
    const { container, rerender } = render(<NodiAvatar />);
    const svg = container.querySelector('svg');
    expect(svg).not.toBeNull();
    expect(svg).toHaveClass('nodi-avatar');
    expect(svg).toHaveAttribute('width', '64');
    expect(svg).toHaveAttribute('height', '64');
    expect(svg).toHaveAttribute('viewBox', '0 0 64 64');
    expect(svg).toHaveAttribute('data-mood', 'idle');

    rerender(<NodiAvatar size={96} className="chat-hero__mascot" />);
    const resized = container.querySelector('svg');
    expect(resized).toHaveAttribute('width', '96');
    expect(resized).toHaveAttribute('height', '96');
    expect(resized).toHaveClass('nodi-avatar', 'chat-hero__mascot');
  });

  it('renders distinct expressions for all four moods while preserving the core Nodi silhouette', () => {
    const expressions = new Set<string>();

    for (const mood of MOODS) {
      const { container } = render(<NodiAvatar mood={mood} />);
      const svg = container.querySelector('svg');
      expect(svg).toHaveAttribute('data-mood', mood);
      expect(svg?.querySelector('.nodi-avatar__body')).toHaveAttribute('fill', 'var(--nodi-body)');
      expect(svg?.querySelector('.nodi-avatar__highlight')).not.toBeNull();
      expect(svg?.querySelector('.nodi-avatar__antenna')).not.toBeNull();

      const face = svg?.querySelector('.nodi-avatar__face');
      expect(face).not.toBeNull();
      expressions.add(face?.innerHTML ?? '');
    }

    expect(expressions.size).toBe(4);
  });

  it('hides from screen readers when decorative is true and leaves aria-hidden unset otherwise', () => {
    const { container, rerender } = render(<NodiAvatar decorative />);
    const hidden = container.querySelector('svg');
    expect(hidden).toHaveAttribute('aria-hidden', 'true');
    expect(hidden).toHaveAttribute('focusable', 'false');

    rerender(<NodiAvatar decorative={false} />);
    const visible = container.querySelector('svg');
    expect(visible).not.toHaveAttribute('aria-hidden');
  });
});
