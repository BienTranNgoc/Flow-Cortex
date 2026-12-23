export const INK = 'var(--nodi-ink)';
export const BODY = 'var(--nodi-body)';
export const WHITE = 'var(--auth-on-ocean)';

/** Small fixed pseudo-random source: the art is the same on every load. */
export function seeded(seed: number): () => number {
  let state = seed;
  return () => {
    state = (state * 16807) % 2147483647;
    return (state - 1) / 2147483646;
  };
}
