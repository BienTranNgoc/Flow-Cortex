export interface NodiMarkProps {
  size?: number;
  className?: string;
}

export function NodiMark({ size = 32, className }: Readonly<NodiMarkProps>) {
  const classes = className ? `nodi-mark ${className}` : 'nodi-mark';
  return (
    <svg
      className={classes}
      width={size}
      height={size}
      viewBox="0 0 32 32"
      aria-hidden="true"
      focusable="false"
    >
      <g className="nodi-mark__antenna">
        <path
          d="M24.8 21.4C27.8 18.8 28.8 14.2 28.2 9.8"
          fill="none"
          stroke="var(--nodi-ink)"
          strokeWidth="2.8"
          strokeLinecap="round"
        />
        <path
          d="M24.8 21.4C27.8 18.8 28.8 14.2 28.2 9.8"
          fill="none"
          stroke="var(--nodi-body)"
          strokeWidth="1.2"
          strokeLinecap="round"
        />
        <circle
          cx="28.2"
          cy="8.2"
          r="2.4"
          fill="var(--nodi-eye)"
          stroke="var(--nodi-ink)"
          strokeWidth="1.4"
        />
        <circle cx="28.2" cy="8.2" r="0.9" fill="var(--nodi-body)" />
      </g>
      <path
        className="nodi-mark__body"
        d="M2.5 22.8C2.5 11.5 7.3 6.5 14 6.5C20.7 6.5 25.5 11.5 25.5 22.8Q22.6 26.2 19.75 23.4Q16.9 26.2 14 23.4Q11.1 26.2 8.25 23.4Q5.4 26.2 2.5 22.8Z"
        fill="var(--nodi-body)"
        stroke="var(--nodi-ink)"
        strokeWidth="1.6"
        strokeLinejoin="round"
      />
      <path
        className="nodi-mark__highlight"
        d="M5.6 14.5Q7.2 9.8 11.5 8.6"
        fill="none"
        stroke="var(--nodi-eye)"
        strokeWidth="1.8"
        strokeLinecap="round"
        opacity="0.88"
      />
      <circle cx="6.4" cy="20.4" r="1.15" fill="var(--nodi-cheek, #5174ff)" opacity="0.85" />
      <circle
        cx="10.8"
        cy="16.4"
        r="3.2"
        fill="var(--nodi-eye)"
        stroke="var(--nodi-ink)"
        strokeWidth="1.4"
      />
      <circle
        cx="17.8"
        cy="16.4"
        r="3.2"
        fill="var(--nodi-eye)"
        stroke="var(--nodi-ink)"
        strokeWidth="1.4"
      />
      <circle cx="11.1" cy="16.7" r="1.55" fill="var(--nodi-ink)" />
      <circle cx="17.5" cy="16.7" r="1.55" fill="var(--nodi-ink)" />
      <circle className="nodi-mark__glint" cx="10.4" cy="15.9" r="0.65" fill="var(--nodi-eye)" />
      <circle className="nodi-mark__glint" cx="16.8" cy="15.9" r="0.65" fill="var(--nodi-eye)" />
      <path
        className="nodi-mark__smile"
        d="M12.6 20.4Q14.3 22.1 16 20.4"
        fill="none"
        stroke="var(--nodi-ink)"
        strokeWidth="1.4"
        strokeLinecap="round"
      />
    </svg>
  );
}
