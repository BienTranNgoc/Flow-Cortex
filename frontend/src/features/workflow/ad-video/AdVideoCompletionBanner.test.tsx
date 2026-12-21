import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { I18nextProvider } from 'react-i18next';
import { describe, expect, it, vi } from 'vitest';
import i18n from '../../../lib/i18n';
import { AdVideoCompletionBanner } from './AdVideoCompletionBanner';

describe('AdVideoCompletionBanner', () => {
  it('renders Nodi completion notice and invokes onViewNow when clicked', async () => {
    const user = userEvent.setup();
    const onViewNow = vi.fn();

    render(
      <I18nextProvider i18n={i18n}>
        <AdVideoCompletionBanner stepCount={6} onViewNow={onViewNow} />
      </I18nextProvider>,
    );

    const banner = screen.getByRole('status', { name: 'Your ad video is ready' });
    expect(banner).toHaveTextContent('Nodi finished!');
    expect(banner).toHaveTextContent('All 6 steps are complete.');
    expect(banner.querySelector('svg.pv-nodi-celebrate-svg')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'View now' }));
    expect(onViewNow).toHaveBeenCalledTimes(1);
  });
});
