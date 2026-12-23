import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { RouterLink } from '../test/RouterLink';
import { Chip, ChipLink } from './Chip';

describe('Chip', () => {
  it('says whether the filter is on, and its count', () => {
    const onClick = vi.fn();
    const { rerender } = render(
      <Chip selected={false} count={2} onClick={onClick}>
        Edited
      </Chip>,
    );
    const chip = screen.getByRole('button', { name: 'Edited 2', pressed: false });

    fireEvent.click(chip);
    expect(onClick).toHaveBeenCalledTimes(1);

    rerender(
      <Chip selected count={0} onClick={onClick}>
        Edited
      </Chip>,
    );
    expect(chip).toHaveAttribute('aria-pressed', 'true');
    expect(chip).toHaveAccessibleName('Edited 0');
  });

  it('does nothing while disabled', () => {
    const onClick = vi.fn();
    render(
      <Chip selected={false} disabled onClick={onClick}>
        Edited
      </Chip>,
    );
    const chip = screen.getByRole('button', { name: 'Edited' });

    fireEvent.click(chip);

    expect(chip).toBeDisabled();
    expect(onClick).not.toHaveBeenCalled();
  });
});

describe('ChipLink', () => {
  it('is a link named by its text alone', () => {
    render(
      <ChipLink as={RouterLink} to="/cv" icon={<span>icon</span>}>
        Check a CV
      </ChipLink>,
    );

    expect(screen.getByRole('link', { name: 'Check a CV' })).toHaveAttribute('href', '/app/cv');
  });
});
