import { render, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { RouterLink } from '../test/RouterLink';
import { Button } from './Button';
import { Card } from './Card';

describe('Card', () => {
  it('has one link, named by its title, and keeps other actions outside it', () => {
    render(
      <Card
        as={RouterLink}
        to="/w/1"
        title="Dub a short video"
        media={<img src="/cover.png" alt="" />}
        footer={<Button>Save</Button>}
      >
        8 steps
      </Card>,
    );

    const link = screen.getByRole('link', { name: 'Dub a short video' });
    expect(link).toHaveAttribute('href', '/app/w/1');
    expect(screen.getAllByRole('link')).toHaveLength(1);
    expect(within(link).queryByRole('button')).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 3, name: 'Dub a short video' })).toBeInTheDocument();
    expect(link).not.toHaveAttribute('aria-current');
  });

  it('says in the markup which card is selected', () => {
    render(<Card href="/w/1" title="Dub a short video" selected />);

    expect(screen.getByRole('link', { current: true })).toHaveAccessibleName('Dub a short video');
  });

  it('is a plain surface without a destination', () => {
    render(
      <Card title="Result" titleAs="h2">
        Ready
      </Card>,
    );

    expect(screen.queryByRole('link')).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: 'Result' })).toBeInTheDocument();
  });
});
