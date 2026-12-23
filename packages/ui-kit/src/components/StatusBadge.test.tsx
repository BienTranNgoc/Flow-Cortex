import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { StatusBadge } from './StatusBadge';

describe('StatusBadge', () => {
  it('states the status in words', () => {
    render(<StatusBadge tone="success">Done</StatusBadge>);

    expect(screen.getByText('Done')).toHaveClass('fc-badge--success');
  });

  it('hides the icon from assistive technology', () => {
    render(<StatusBadge icon={<svg data-testid="icon" />}>Waiting</StatusBadge>);

    expect(screen.getByTestId('icon').parentElement).toHaveAttribute('aria-hidden', 'true');
  });

  it('shows the pulsing dot instead of the icon', () => {
    const { container } = render(
      <StatusBadge tone="info" pulse icon={<svg data-testid="icon" />}>
        Running
      </StatusBadge>,
    );

    expect(screen.queryByTestId('icon')).not.toBeInTheDocument();
    expect(container.querySelector('.fc-badge__dot')).toBeInTheDocument();
  });
});
