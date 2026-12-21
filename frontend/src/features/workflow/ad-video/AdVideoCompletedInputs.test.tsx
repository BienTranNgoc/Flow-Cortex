import type { RunInputResponse, RunStepResponse } from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { I18nextProvider } from 'react-i18next';
import i18n from '../../../lib/i18n';
import { AdVideoCompletedInputs } from './AdVideoCompletedInputs';

const mockUseRunInputsQuery = vi.fn();

vi.mock('../useWorkflows', () => ({
  useRunInputsQuery: (...args: unknown[]) => mockUseRunInputsQuery(...args),
}));

function renderInputs(props: {
  inputs: RunInputResponse[];
  isMcTemplate?: boolean;
  steps?: RunStepResponse[];
  sceneNote?: string;
  scenePreset?: string;
}) {
  mockUseRunInputsQuery.mockReturnValue({
    data: props.inputs,
    isPending: false,
    isError: false,
    refetch: vi.fn(),
  });
  const queryClient = new QueryClient();
  return render(
    <I18nextProvider i18n={i18n}>
      <QueryClientProvider client={queryClient}>
        <AdVideoCompletedInputs
          runId="r-1"
          brief={{
            productName: 'Royal M239 Helmet',
            description: 'Lightweight ABS half-helmet with integrated UV visor.',
            scenePreset: props.scenePreset,
            sceneNote: props.sceneNote,
          }}
          isMcTemplate={props.isMcTemplate ?? false}
          steps={props.steps ?? []}
        />
      </QueryClientProvider>
    </I18nextProvider>,
  );
}

describe('AdVideoCompletedInputs', () => {
  afterEach(() => {
    vi.clearAllMocks();
  });

  it('starts collapsed with a minimal toggle and expands to show all images and lightbox', async () => {
    const user = userEvent.setup();
    const expiresAt = '2099-01-01T00:00:00Z';
    renderInputs({
      inputs: [
        { bindingKey: 'image', kind: 'image', url: 'https://cdn.test/p1.png', mimeType: 'image/png', expiresAt },
        { bindingKey: 'image_2', kind: 'image', url: 'https://cdn.test/p2.png', mimeType: 'image/png', expiresAt },
        { bindingKey: 'image_3', kind: 'image', url: 'https://cdn.test/p3.png', mimeType: 'image/png', expiresAt },
        { bindingKey: 'mc', kind: 'image', url: 'https://cdn.test/mc.png', mimeType: 'image/png', expiresAt },
        { bindingKey: 'background', kind: 'image', url: 'https://cdn.test/bg.png', mimeType: 'image/png', expiresAt },
      ],
      isMcTemplate: true,
      sceneNote: 'Warm morning sunlight in a modern showroom',
      steps: [
        {
          id: 's4',
          stepOrder: 4,
          type: 'generate_speech',
          status: 'completed',
          output: JSON.stringify({ voice: 'female-v1', durationMs: 9000 }),
        } as RunStepResponse,
      ],
    });

    const toggle = screen.getByRole('button', { name: 'Input' });
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(toggle).toHaveTextContent(/^Input$/);

    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'true');

    const region = screen.getByRole('region', { name: 'Product brief' });
    expect(within(region).getByText('Royal M239 Helmet')).toBeInTheDocument();
    expect(
      within(region).getByText('Lightweight ABS half-helmet with integrated UV visor.'),
    ).toBeInTheDocument();
    expect(
      within(region).getByText('Warm morning sunlight in a modern showroom'),
    ).toBeInTheDocument();

    expect(within(region).getByAltText('Input image 1')).toHaveAttribute(
      'src',
      'https://cdn.test/p1.png',
    );
    expect(within(region).getByAltText('Input image 2')).toHaveAttribute(
      'src',
      'https://cdn.test/p2.png',
    );
    expect(within(region).getByAltText('Input image 3')).toHaveAttribute(
      'src',
      'https://cdn.test/p3.png',
    );
    expect(within(region).getByAltText('MC host')).toHaveAttribute(
      'src',
      'https://cdn.test/mc.png',
    );
    expect(within(region).getByAltText('Background')).toHaveAttribute(
      'src',
      'https://cdn.test/bg.png',
    );

    const zoomBtn = within(region).getByRole('button', { name: /Zoom Product photo 2\/3/i });
    await user.click(zoomBtn);
    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByText('Product photo 2/3')).toBeInTheDocument();
    expect(within(dialog).getByRole('img')).toHaveAttribute('src', 'https://cdn.test/p2.png');
    const closeBtn = within(dialog).getByRole('button', { name: 'Close preview' });
    expect(closeBtn).toHaveFocus();

    await user.click(closeBtn);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(zoomBtn).toHaveFocus();
  });
});
