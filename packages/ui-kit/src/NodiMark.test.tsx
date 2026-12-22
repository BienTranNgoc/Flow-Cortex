import { render } from '@testing-library/react';
import { NodiMark } from './NodiMark';

describe('NodiMark', () => {
  it('renders a 32x32 decorative svg with viewBox 0 0 32 32 by default', () => {
    const { container } = render(<NodiMark />);
    const svg = container.querySelector('svg');
    expect(svg).not.toBeNull();
    expect(svg).toHaveClass('nodi-mark');
    expect(svg).toHaveAttribute('width', '32');
    expect(svg).toHaveAttribute('height', '32');
    expect(svg).toHaveAttribute('viewBox', '0 0 32 32');
    expect(svg).toHaveAttribute('aria-hidden', 'true');
    expect(svg).toHaveAttribute('focusable', 'false');
  });

  it('respects custom size and merges custom className with nodi-mark', () => {
    const { container } = render(<NodiMark size={28} className="sidebar-brand__mark" />);
    const svg = container.querySelector('svg');
    expect(svg).toHaveAttribute('width', '28');
    expect(svg).toHaveAttribute('height', '28');
    expect(svg).toHaveClass('nodi-mark', 'sidebar-brand__mark');
  });

  it('renders the updated Nodi silhouette with specular highlight, eye glints, smile, and node antenna', () => {
    const { container } = render(<NodiMark size={48} />);
    const svg = container.querySelector('svg');
    expect(svg?.querySelector('.nodi-mark__body')).toHaveAttribute('fill', 'var(--nodi-body)');
    expect(svg?.querySelector('.nodi-mark__highlight')).not.toBeNull();
    expect(svg?.querySelectorAll('.nodi-mark__glint')).toHaveLength(2);
    expect(svg?.querySelector('.nodi-mark__smile')).not.toBeNull();
    expect(svg?.querySelector('.nodi-mark__antenna')).not.toBeNull();
  });
});
