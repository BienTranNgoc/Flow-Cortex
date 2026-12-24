import type { ReactNode } from 'react';
import type { NodiPose } from './nodiPeekState';

interface NodiPeekProps {
  pose: NodiPose;
  /** A seasonal hat, drawn over the face and under the hands. */
  hat?: ReactNode;
}

const outline = { stroke: 'var(--nodi-ink)', strokeLinecap: 'round', fill: 'none' } as const;
const limb = { stroke: 'var(--nodi-body)', strokeLinecap: 'round', fill: 'none' } as const;

/** Card-edge mascot; part groups are shown or hidden by CSS keyed on `data-pose`. */
export function NodiPeek({ pose, hat }: NodiPeekProps) {
  return (
    <svg className="nodi-peek" data-pose={pose} viewBox="0 0 120 120" aria-hidden="true">
      <g className="nodi-peek__antenna">
        <path d="M91 79C102 70 107 52 106 34" strokeWidth="9.5" {...outline} />
        <path d="M91 79C102 70 107 52 106 34" strokeWidth="4.2" {...limb} />
        <circle
          cx="106"
          cy="28"
          r="7"
          fill="var(--nodi-eye)"
          stroke="var(--nodi-ink)"
          strokeWidth="4"
        />
        <circle cx="106" cy="28" r="2.8" fill="var(--nodi-body)" />
      </g>
      <path
        d="M16 84C16 42 33 22 55 22S94 42 94 84Q84.2 94 74.5 85.8Q64.8 94 55 85.8Q45.2 94 35.5 85.8Q25.8 94 16 84Z"
        fill="var(--nodi-body)"
        stroke="var(--nodi-ink)"
        strokeWidth="5"
        strokeLinejoin="round"
      />
      <path
        d="M27 52Q32 35 47 30"
        stroke="var(--nodi-eye)"
        strokeWidth="5.2"
        strokeLinecap="round"
        fill="none"
        opacity="0.88"
      />
      <circle cx="25.5" cy="60" r="2.2" fill="var(--nodi-eye)" opacity="0.72" />
      <circle cx="29" cy="73" r="4.2" fill="var(--nodi-cheek)" opacity="0.88" />
      <g className="nodi-peek__eyes">
        <circle
          cx="43.5"
          cy="58"
          r="11.5"
          fill="var(--nodi-eye)"
          stroke="var(--nodi-ink)"
          strokeWidth="4"
        />
        <circle
          cx="68.5"
          cy="58"
          r="11.5"
          fill="var(--nodi-eye)"
          stroke="var(--nodi-ink)"
          strokeWidth="4"
        />
        <g className="nodi-peek__pupils">
          <circle cx="44.5" cy="59.5" r="5.5" fill="var(--nodi-ink)" />
          <circle cx="67.5" cy="59.5" r="5.5" fill="var(--nodi-ink)" />
          <circle cx="42.2" cy="57" r="2.1" fill="var(--nodi-eye)" />
          <circle cx="65.2" cy="57" r="2.1" fill="var(--nodi-eye)" />
          <circle cx="46.6" cy="62" r="0.9" fill="var(--nodi-eye)" />
          <circle cx="69.6" cy="62" r="0.9" fill="var(--nodi-eye)" />
        </g>
      </g>
      <path
        className="nodi-peek__mouth"
        d="M49.5 74.5Q56 80.5 62.5 74.5"
        strokeWidth="4"
        {...outline}
      />
      <g className="nodi-peek__worried">
        <path d="M33 41Q42 39 50 33" strokeWidth="3.5" {...outline} />
        <path d="M79 41Q70 39 62 33" strokeWidth="3.5" {...outline} />
        <ellipse cx="56" cy="77.5" rx="3.5" ry="4.5" fill="var(--nodi-ink)" />
      </g>
      <g className="nodi-peek__happy">
        <path d="M35.5 61Q43.5 50 51.5 61" strokeWidth="4" strokeLinejoin="round" {...outline} />
        <path d="M60.5 61Q68.5 50 76.5 61" strokeWidth="4" strokeLinejoin="round" {...outline} />
        <path
          d="M46 71.5Q56 85.5 66 71.5Z"
          fill="var(--nodi-ink)"
          stroke="var(--nodi-ink)"
          strokeWidth="3"
          strokeLinejoin="round"
        />
        <path d="M51 77.5Q56 81.5 61 77.5" fill="var(--nodi-blush)" />
        <circle cx="32" cy="72" r="4.5" fill="var(--nodi-blush)" opacity="0.6" />
        <circle cx="80" cy="72" r="4.5" fill="var(--nodi-blush)" opacity="0.6" />
      </g>
      {hat && <g className="nodi-peek__hat">{hat}</g>}
      <g className="nodi-peek__shy">
        <path d="M25 98C25 80 35 66 49 60" strokeWidth="12" {...outline} />
        <path d="M25 98C25 80 35 66 49 60" strokeWidth="6" {...limb} />
        <path d="M87 98C87 80 77 66 63 60" strokeWidth="12" {...outline} />
        <path d="M87 98C87 80 77 66 63 60" strokeWidth="6" {...limb} />
        <circle cx="31" cy="72" r="5" fill="var(--nodi-blush)" opacity="0.6" />
        <circle cx="81" cy="72" r="5" fill="var(--nodi-blush)" opacity="0.6" />
      </g>
      <path d="M39 88C39 98 35 104 35 112" strokeWidth="10" {...outline} />
      <path d="M39 88C39 98 35 104 35 112" strokeWidth="5" {...limb} />
      <path d="M71 88C71 98 75 104 75 112" strokeWidth="10" {...outline} />
      <path d="M71 88C71 98 75 104 75 112" strokeWidth="5" {...limb} />
    </svg>
  );
}
