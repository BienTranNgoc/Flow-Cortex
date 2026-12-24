import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { MockInstance } from 'vitest';
import { TemplateChoiceStep } from './TemplateChoiceStep';
import { TemplateSampleVideo } from './TemplateSampleVideo';

function stubReducedMotion(matches: boolean) {
  vi.stubGlobal(
    'matchMedia',
    vi.fn().mockImplementation((query: string) => ({
      matches: query === '(prefers-reduced-motion: reduce)' ? matches : false,
      media: query,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    })),
  );
}

describe('TemplateSampleVideo', () => {
  let playSpy: MockInstance<[], Promise<void>>;

  beforeEach(() => {
    playSpy = vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined);
    vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => undefined);
    stubReducedMotion(false);
  });

  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('uses preload="metadata" and includes a captions track', () => {
    const { container } = render(
      <TemplateSampleVideo templateId="showroom-v1" alt="Product showroom" active={false} />,
    );

    const video = container.querySelector('video');
    expect(video).not.toBeNull();
    expect(video).toHaveAttribute('preload', 'metadata');
    const track = video?.querySelector('track[kind="captions"]');
    expect(track).not.toBeNull();
  });

  it('does not call play() when prefers-reduced-motion is reduce even when active=true', () => {
    stubReducedMotion(true);
    render(<TemplateSampleVideo templateId="showroom-v1" alt="Product showroom" active={true} />);

    expect(playSpy).not.toHaveBeenCalled();
  });

  it('calls play() when active=true and reduced motion is not enabled', () => {
    render(<TemplateSampleVideo templateId="showroom-v1" alt="Product showroom" active={true} />);

    expect(playSpy).toHaveBeenCalledTimes(1);
  });
});

describe('TemplateChoiceStep preview', () => {
  let playSpy: MockInstance<[], Promise<void>>;
  let pauseSpy: MockInstance<[], void>;

  beforeEach(() => {
    playSpy = vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined);
    pauseSpy = vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => undefined);
    stubReducedMotion(false);
  });

  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('plays on hover, pauses on leave, and selects on click', async () => {
    const user = userEvent.setup();
    const onChoose = vi.fn();
    render(
      <TemplateChoiceStep
        templates={[
          {
            id: 'showroom-v1',
            version: 1,
            maxProductImages: 3,
            requiredRoles: ['product'],
            optionalRoles: ['background'],
            available: true,
          },
          {
            id: 'mc-v1',
            version: 1,
            maxProductImages: 3,
            requiredRoles: ['product', 'mc'],
            optionalRoles: ['background'],
            available: false,
          },
        ]}
        loading={false}
        failed={false}
        onRetry={vi.fn()}
        posterByTemplate={{}}
        onChoose={onChoose}
      />,
    );

    const card = screen.getByRole('button', { name: /Product showroom/ });
    await user.hover(card);
    expect(playSpy).toHaveBeenCalledTimes(1);
    expect(onChoose).not.toHaveBeenCalled();

    pauseSpy.mockClear();
    await user.unhover(card);
    expect(pauseSpy).toHaveBeenCalledTimes(1);

    await user.click(card);
    expect(onChoose).toHaveBeenCalledWith('showroom-v1');
  });

  it('plays and pauses on touch without selecting the template, even with reduced motion', async () => {
    stubReducedMotion(true);
    const user = userEvent.setup();
    const onChoose = vi.fn();
    render(
      <TemplateChoiceStep
        templates={[]}
        loading={false}
        failed={false}
        onRetry={vi.fn()}
        posterByTemplate={{}}
        onChoose={onChoose}
      />,
    );

    const preview = screen.getByRole('button', { name: 'Preview sample' });
    expect(preview).toHaveAccessibleDescription('Product showroom');
    expect(preview).toHaveAttribute('aria-pressed', 'false');
    await user.pointer({ keys: '[TouchA]', target: preview });
    expect(playSpy).toHaveBeenCalledTimes(1);
    expect(preview).toHaveAttribute('aria-pressed', 'true');

    pauseSpy.mockClear();
    await user.pointer({ keys: '[TouchA]', target: preview });
    expect(pauseSpy).toHaveBeenCalledTimes(1);
    expect(preview).toHaveAttribute('aria-pressed', 'false');
    expect(onChoose).not.toHaveBeenCalled();

    await user.pointer({
      keys: '[TouchA]',
      target: screen.getByRole('button', { name: /Product showroom/ }),
    });
    expect(onChoose).toHaveBeenCalledWith('showroom-v1');
  });

  it('keeps mc-v1 disabled in fallback templates when catalog returns empty', () => {
    render(
      <TemplateChoiceStep
        templates={[]}
        loading={false}
        failed={false}
        onRetry={vi.fn()}
        posterByTemplate={{}}
        onChoose={vi.fn()}
      />,
    );

    expect(screen.getByRole('button', { name: /Product showroom/ })).toBeEnabled();
    expect(screen.getByRole('button', { name: /MC presents the product/ })).toBeDisabled();
    expect(screen.getByRole('button', { name: /Product film/ })).toBeDisabled();
  });
});
