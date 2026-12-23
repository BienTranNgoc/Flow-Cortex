/** Rising bars: the first `step` of `steps` are solid. */
export function TierIcon({ step, steps }: Readonly<{ step: number; steps: number }>) {
  return (
    <svg width="22" height="22" viewBox="0 0 22 22">
      {Array.from({ length: steps }, (_, bar) => (
        <rect
          key={bar}
          x={2 + bar * (18 / steps)}
          y={15 - bar * (12 / steps)}
          width={18 / steps - 2}
          height={5 + bar * (12 / steps)}
          rx="1.5"
          fill="currentColor"
          opacity={bar < step ? 1 : 0.25}
        />
      ))}
    </svg>
  );
}

export function TickIcon() {
  return (
    <svg width="14" height="14" viewBox="0 0 14 14" aria-hidden="true">
      <path d="M2 7.5 5.5 11 12 3.5" fill="none" stroke="currentColor" strokeWidth="2" />
    </svg>
  );
}
