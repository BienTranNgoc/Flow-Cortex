export type NodiAvatarMood = 'idle' | 'thinking' | 'happy' | 'error';

export interface NodiAvatarProps {
  size?: number;
  mood?: NodiAvatarMood;
  decorative?: boolean;
  className?: string;
}

const NODE_FILL: Record<NodiAvatarMood, string> = {
  idle: 'var(--nodi-body)',
  thinking: 'var(--nodi-cheek, #5174ff)',
  happy: 'var(--nodi-body)',
  error: 'var(--red, #b8264b)',
};

function Face({ mood }: Readonly<{ mood: NodiAvatarMood }>) {
  if (mood === 'happy') {
    return (
      <g className="nodi-avatar__face">
        <path
          d="M11 7.5L12.2 10.6L15.3 11.8L12.2 13L11 16.1L9.8 13L6.7 11.8L9.8 10.6Z"
          fill="var(--nodi-body)"
          stroke="var(--nodi-ink)"
          strokeWidth="1.1"
          strokeLinejoin="round"
        />
        <ellipse cx="15.2" cy="39" rx="2.8" ry="1.8" fill="var(--nodi-blush, #ff8fa3)" opacity="0.75" />
        <ellipse cx="42.2" cy="39" rx="2.8" ry="1.8" fill="var(--nodi-blush, #ff8fa3)" opacity="0.75" />
        <path
          d="M17.5 34Q22 27.5 26.5 34"
          fill="none"
          stroke="var(--nodi-ink)"
          strokeWidth="2.8"
          strokeLinecap="round"
        />
        <path
          d="M31 34Q35.5 27.5 40 34"
          fill="none"
          stroke="var(--nodi-ink)"
          strokeWidth="2.8"
          strokeLinecap="round"
        />
        <path
          d="M23.5 39.5Q28.8 46.8 34 39.5Z"
          fill="var(--nodi-ink)"
          stroke="var(--nodi-ink)"
          strokeWidth="1.8"
          strokeLinejoin="round"
        />
        <path d="M26.5 42.8Q28.8 44.8 31 42.8" fill="var(--nodi-blush, #ff8fa3)" />
      </g>
    );
  }

  if (mood === 'thinking') {
    return (
      <g className="nodi-avatar__face">
        <circle cx="8" cy="11.5" r="1.5" fill="var(--nodi-body)" stroke="var(--nodi-ink)" strokeWidth="1.2" />
        <circle cx="12.6" cy="8.5" r="1.9" fill="var(--nodi-body)" stroke="var(--nodi-ink)" strokeWidth="1.2" />
        <circle cx="18.2" cy="7.4" r="2.3" fill="var(--nodi-body)" stroke="var(--nodi-ink)" strokeWidth="1.2" />
        <circle cx="22" cy="33" r="6.2" fill="var(--nodi-eye)" stroke="var(--nodi-ink)" strokeWidth="2.4" />
        <circle cx="35.5" cy="33" r="6.2" fill="var(--nodi-eye)" stroke="var(--nodi-ink)" strokeWidth="2.4" />
        <circle cx="23.8" cy="30.8" r="2.8" fill="var(--nodi-ink)" />
        <circle cx="37.3" cy="30.8" r="2.8" fill="var(--nodi-ink)" />
        <circle cx="22.6" cy="29.6" r="1.1" fill="var(--nodi-eye)" />
        <circle cx="36.1" cy="29.6" r="1.1" fill="var(--nodi-eye)" />
        <path
          d="M31.5 24.4Q35.5 22.8 39.5 24.8"
          fill="none"
          stroke="var(--nodi-ink)"
          strokeWidth="2"
          strokeLinecap="round"
        />
        <path
          d="M26.5 42.2Q28.8 40.6 31.2 42.2"
          fill="none"
          stroke="var(--nodi-ink)"
          strokeWidth="2.2"
          strokeLinecap="round"
        />
      </g>
    );
  }

  if (mood === 'error') {
    return (
      <g className="nodi-avatar__face">
        <path
          d="M17.5 26.2L25.5 23.8"
          fill="none"
          stroke="var(--nodi-ink)"
          strokeWidth="2.2"
          strokeLinecap="round"
        />
        <path
          d="M40 26.2L32 23.8"
          fill="none"
          stroke="var(--nodi-ink)"
          strokeWidth="2.2"
          strokeLinecap="round"
        />
        <circle cx="22" cy="33.5" r="6.2" fill="var(--nodi-eye)" stroke="var(--nodi-ink)" strokeWidth="2.4" />
        <circle cx="35.5" cy="33.5" r="6.2" fill="var(--nodi-eye)" stroke="var(--nodi-ink)" strokeWidth="2.4" />
        <circle cx="22" cy="34.5" r="2.7" fill="var(--nodi-ink)" />
        <circle cx="35.5" cy="34.5" r="2.7" fill="var(--nodi-ink)" />
        <circle cx="20.9" cy="33.2" r="1.1" fill="var(--nodi-eye)" />
        <circle cx="34.4" cy="33.2" r="1.1" fill="var(--nodi-eye)" />
        <path
          d="M25.2 43.2Q28.8 39.8 32.4 43.2"
          fill="none"
          stroke="var(--nodi-ink)"
          strokeWidth="2.4"
          strokeLinecap="round"
        />
      </g>
    );
  }

  return (
    <g className="nodi-avatar__face">
      <circle cx="22" cy="33" r="6.2" fill="var(--nodi-eye)" stroke="var(--nodi-ink)" strokeWidth="2.4" />
      <circle cx="35.5" cy="33" r="6.2" fill="var(--nodi-eye)" stroke="var(--nodi-ink)" strokeWidth="2.4" />
      <circle cx="22.8" cy="33.5" r="3" fill="var(--nodi-ink)" />
      <circle cx="34.7" cy="33.5" r="3" fill="var(--nodi-ink)" />
      <circle cx="21.4" cy="32" r="1.2" fill="var(--nodi-eye)" />
      <circle cx="33.3" cy="32" r="1.2" fill="var(--nodi-eye)" />
      <path
        d="M25.5 41.2Q28.8 44.4 32.1 41.2"
        fill="none"
        stroke="var(--nodi-ink)"
        strokeWidth="2.4"
        strokeLinecap="round"
      />
    </g>
  );
}

export function NodiAvatar({
  size = 64,
  mood = 'idle',
  decorative = false,
  className,
}: Readonly<NodiAvatarProps>) {
  const classes = className ? `nodi-avatar ${className}` : 'nodi-avatar';
  return (
    <svg
      className={classes}
      data-mood={mood}
      width={size}
      height={size}
      viewBox="0 0 64 64"
      aria-hidden={decorative ? 'true' : undefined}
      focusable="false"
    >
      <g className="nodi-avatar__antenna">
        <path
          d="M49 43C55.5 38 57.5 29 56.2 20"
          fill="none"
          stroke="var(--nodi-ink)"
          strokeWidth="5"
          strokeLinecap="round"
        />
        <path
          d="M49 43C55.5 38 57.5 29 56.2 20"
          fill="none"
          stroke="var(--nodi-body)"
          strokeWidth="2.2"
          strokeLinecap="round"
        />
        <circle
          cx="56.2"
          cy="16.5"
          r="4.2"
          fill="var(--nodi-eye)"
          stroke="var(--nodi-ink)"
          strokeWidth="2.4"
        />
        <circle cx="56.2" cy="16.5" r="1.8" fill={NODE_FILL[mood]} />
      </g>
      <path
        className="nodi-avatar__body"
        d="M6 46C6 23.5 15.5 13 28.5 13C41.5 13 51 23.5 51 46Q45.4 52.5 39.75 47.2Q34.1 52.5 28.5 47.2Q22.9 52.5 17.25 47.2Q11.6 52.5 6 46Z"
        fill="var(--nodi-body)"
        stroke="var(--nodi-ink)"
        strokeWidth="2.8"
        strokeLinejoin="round"
      />
      <path
        className="nodi-avatar__highlight"
        d="M12 29.5Q15.2 19.5 23.5 17.2"
        fill="none"
        stroke="var(--nodi-eye)"
        strokeWidth="3.2"
        strokeLinecap="round"
        opacity="0.88"
      />
      <circle cx="11.2" cy="34.2" r="1.3" fill="var(--nodi-eye)" opacity="0.72" />
      {mood !== 'happy' && (
        <circle cx="13.8" cy="40.5" r="2.2" fill="var(--nodi-cheek, #5174ff)" opacity="0.85" />
      )}
      <Face mood={mood} />
    </svg>
  );
}
