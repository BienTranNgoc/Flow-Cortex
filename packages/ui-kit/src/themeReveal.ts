interface ViewTransitionLike {
  readonly ready: Promise<unknown>;
  readonly finished: Promise<unknown>;
}

type StartViewTransition = (update: () => void) => ViewTransitionLike;

let activeTransitionId = 0;

function prefersReducedMotion(): boolean {
  return (
    typeof window !== 'undefined' &&
    typeof window.matchMedia === 'function' &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  );
}

/**
 * Runs a theme change inside a circular View Transition expanding from `trigger`.
 * Falls back to an immediate update when View Transitions are unsupported or reduced motion is on.
 */
export function runThemeReveal(trigger: HTMLElement | null, apply: () => void): void {
  if (typeof document === 'undefined' || typeof window === 'undefined' || prefersReducedMotion()) {
    apply();
    return;
  }

  const startViewTransition = (
    document as Document & { startViewTransition?: StartViewTransition }
  ).startViewTransition;
  if (typeof startViewTransition !== 'function') {
    apply();
    return;
  }

  const rect = trigger?.getBoundingClientRect();
  const x = rect && (rect.width > 0 || rect.height > 0)
    ? rect.left + rect.width / 2
    : window.innerWidth / 2;
  const y = rect && (rect.width > 0 || rect.height > 0)
    ? rect.top + rect.height / 2
    : window.innerHeight / 2;
  const endRadius = Math.hypot(
    Math.max(x, window.innerWidth - x),
    Math.max(y, window.innerHeight - y),
  );

  const root = document.documentElement;
  const transitionId = ++activeTransitionId;
  root.classList.add('theme-transitioning');

  let transition: ViewTransitionLike;
  try {
    transition = startViewTransition.call(document, apply);
  } catch {
    if (transitionId === activeTransitionId) {
      root.classList.remove('theme-transitioning');
    }
    apply();
    return;
  }

  transition.ready
    .then(() => {
      if (transitionId !== activeTransitionId || typeof root.animate !== 'function') return;
      root.animate(
        {
          clipPath: [
            `circle(0px at ${x}px ${y}px)`,
            `circle(${endRadius}px at ${x}px ${y}px)`,
          ],
        },
        {
          duration: 500,
          easing: 'ease-in-out',
          pseudoElement: '::view-transition-new(root)',
        },
      );
    })
    .catch(() => {
      // Transition skipped or aborted; theme state is already applied.
    });

  transition.finished
    .catch(() => {})
    .finally(() => {
      if (transitionId === activeTransitionId) {
        root.classList.remove('theme-transitioning');
      }
    });
}
