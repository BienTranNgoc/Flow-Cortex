const REDUCED_MOTION_QUERY = '(prefers-reduced-motion: reduce)';

function standardDuration(): number {
  const raw = getComputedStyle(document.documentElement).getPropertyValue('--dur-standard').trim();
  const value = Number.parseFloat(raw);
  if (!Number.isFinite(value)) return 0;
  return raw.endsWith('ms') ? value : value * 1000;
}

/** Length of a viewport change in ms: the standard duration, 0 when the member asks for less motion. */
export function viewDuration(): number {
  const reduced =
    typeof window.matchMedia === 'function' && window.matchMedia(REDUCED_MOTION_QUERY).matches;
  return reduced ? 0 : standardDuration();
}
