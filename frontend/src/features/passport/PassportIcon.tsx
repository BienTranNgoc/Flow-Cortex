const PATHS = {
  kept: 'M5 12.5l4.5 4.5L19 7.5',
  edited: 'M4 20l1-4L16.5 4.5l3 3L8 19l-4 1z',
  shortened: 'M4 7h16M4 12h10M4 17h6',
  match: 'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM8 12.5l2.8 2.8L16 9.5',
  info: 'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 11v5.5M12 7.5v.01',
} as const;

export type PassportIconName = keyof typeof PATHS;

/** Decoration only: a word always stands beside it. */
export function PassportIcon({ name }: Readonly<{ name: PassportIconName }>) {
  return (
    <svg
      className="passport-icon"
      width="20"
      height="20"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d={PATHS[name]} />
    </svg>
  );
}
