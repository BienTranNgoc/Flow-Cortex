import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { RouterLink } from '../test/RouterLink';
import { StateView } from './StateView';

describe('StateView', () => {
  it('announces a failure and offers the retry', () => {
    const onClick = vi.fn();
    render(
      <StateView
        kind="error"
        title="Runs could not be loaded"
        body="Check the network."
        action={{ label: 'Try again', onClick }}
      />,
    );

    expect(screen.getByRole('alert')).toHaveTextContent('Runs could not be loaded');
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(onClick).toHaveBeenCalledTimes(1);
  });

  it('ignores another retry while one is running', () => {
    const onClick = vi.fn();
    render(
      <StateView
        kind="error"
        title="Runs could not be loaded"
        action={{ label: 'Try again', onClick, loading: true }}
      />,
    );

    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));

    expect(onClick).not.toHaveBeenCalled();
  });

  it.each(['empty', 'noMatch'] as const)('does not raise an alert for %s', (kind) => {
    render(
      <StateView
        kind={kind}
        title="Nothing saved yet"
        action={{ label: 'See all templates', as: RouterLink, to: '/templates' }}
      />,
    );

    expect(screen.getByText('Nothing saved yet')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'See all templates' })).toHaveAttribute(
      'href',
      '/app/templates',
    );
  });
});
