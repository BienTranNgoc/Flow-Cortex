import { fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { createUseTheme, type Theme } from './createUseTheme';
import { ThemeToggle } from './ThemeToggle';

const STORAGE_KEY = 'flow-cortex:ui-kit-test:theme';
const { useTheme } = createUseTheme({ storageKey: STORAGE_KEY, systemDefault: 'light' });

const LABELS = {
  switchToLight: 'Switch to light theme',
  switchToDark: 'Switch to dark theme',
  light: 'Light',
  dark: 'Dark',
};

function WiredToggle({ compact }: { readonly compact?: boolean }) {
  const { theme, toggle } = useTheme();
  return <ThemeToggle theme={theme} onToggle={toggle} compact={compact ?? false} labels={LABELS} />;
}

afterEach(() => {
  document.documentElement.removeAttribute('data-theme');
  try {
    localStorage.removeItem(STORAGE_KEY);
  } catch {
    // localStorage may be unavailable in jsdom; nothing to clean.
  }
});

describe('ThemeToggle', () => {
  it('switches the root theme attribute and persists the choice when wired to useTheme', () => {
    document.documentElement.setAttribute('data-theme', 'light');
    render(<WiredToggle />);

    fireEvent.click(screen.getByRole('button', { name: /switch to dark theme/i }));

    expect(document.documentElement.getAttribute('data-theme')).toBe('dark');
    expect(localStorage.getItem(STORAGE_KEY)).toBe('dark');
    expect(screen.getByRole('button', { name: /switch to light theme/i })).toBeInTheDocument();
  });

  it('renders the "switch to light" label when the active theme is dark', () => {
    render(<ThemeToggle theme="dark" onToggle={() => {}} labels={LABELS} />);
    expect(screen.getByRole('button', { name: /switch to light theme/i })).toBeInTheDocument();
  });

  it('calls onToggle on click and shows the destination label only when not compact', () => {
    function Harness({ compact }: { readonly compact: boolean }) {
      const [theme, setTheme] = useState<Theme>('light');
      return (
        <ThemeToggle
          theme={theme}
          compact={compact}
          labels={LABELS}
          onToggle={() => setTheme((current) => (current === 'dark' ? 'light' : 'dark'))}
        />
      );
    }
    const { rerender } = render(<Harness compact={false} />);
    expect(screen.getByRole('button')).toHaveTextContent('Dark');

    fireEvent.click(screen.getByRole('button'));
    expect(screen.getByRole('button')).toHaveTextContent('Light');

    rerender(<Harness compact />);
    expect(screen.getByRole('button')).toHaveClass('cortex-theme-toggle--compact');
    expect(screen.getByRole('button').textContent).toBe('');
  });

  it('runs a circular view transition when supported and removes the transitioning class on finish', async () => {
    let resolveReady!: () => void;
    let resolveFinished!: () => void;
    const ready = new Promise<void>((resolve) => {
      resolveReady = resolve;
    });
    const finished = new Promise<void>((resolve) => {
      resolveFinished = resolve;
    });
    const animate = vi.fn();
    const startViewTransition = vi.fn((update: () => void) => {
      update();
      return { ready, finished };
    });

    Object.defineProperty(document, 'startViewTransition', {
      configurable: true,
      value: startViewTransition,
    });
    Object.defineProperty(document.documentElement, 'animate', {
      configurable: true,
      value: animate,
    });

    try {
      const onToggle = vi.fn();
      render(<ThemeToggle theme="light" onToggle={onToggle} labels={LABELS} />);

      fireEvent.click(screen.getByRole('button'));

      expect(startViewTransition).toHaveBeenCalledTimes(1);
      expect(onToggle).toHaveBeenCalledTimes(1);
      expect(document.documentElement).toHaveClass('theme-transitioning');

      resolveReady();
      await ready;
      await Promise.resolve();

      expect(animate).toHaveBeenCalledWith(
        expect.objectContaining({
          clipPath: [expect.stringMatching(/^circle\(0px at /), expect.stringMatching(/^circle\(/)],
        }),
        expect.objectContaining({
          duration: 500,
          easing: 'ease-in-out',
          pseudoElement: '::view-transition-new(root)',
        }),
      );

      resolveFinished();
      await finished;
      await Promise.resolve();

      expect(document.documentElement).not.toHaveClass('theme-transitioning');
    } finally {
      Reflect.deleteProperty(document, 'startViewTransition');
      Reflect.deleteProperty(document.documentElement, 'animate');
    }
  });

  it('skips the view transition when prefers-reduced-motion is enabled', () => {
    const startViewTransition = vi.fn();
    const matchMedia = vi.fn().mockReturnValue({ matches: true });
    Object.defineProperty(document, 'startViewTransition', {
      configurable: true,
      value: startViewTransition,
    });
    const originalMatchMedia = window.matchMedia;
    Object.defineProperty(window, 'matchMedia', {
      configurable: true,
      value: matchMedia,
    });

    try {
      const onToggle = vi.fn();
      render(<ThemeToggle theme="light" onToggle={onToggle} labels={LABELS} />);
      fireEvent.click(screen.getByRole('button'));

      expect(onToggle).toHaveBeenCalledTimes(1);
      expect(startViewTransition).not.toHaveBeenCalled();
    } finally {
      Reflect.deleteProperty(document, 'startViewTransition');
      Object.defineProperty(window, 'matchMedia', {
        configurable: true,
        value: originalMatchMedia,
      });
    }
  });
});
