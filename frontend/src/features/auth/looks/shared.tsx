import type { ReactNode } from 'react';
import { BODY, INK, seeded, WHITE } from './palette';
import './seasonal.css';

function Limb({ d, width, fill }: { d: string; width: number; fill: number }) {
  return (
    <g fill="none" strokeLinecap="round">
      <path d={d} stroke={INK} strokeWidth={width} />
      <path d={d} stroke={BODY} strokeWidth={fill} />
    </g>
  );
}

function Hand({ cx, cy }: { cx: number; cy: number }) {
  return <circle cx={cx} cy={cy} r="17" fill={BODY} stroke={INK} strokeWidth="8" />;
}

const SCALLOPS = [1806, 1734, 1662, 1590, 1518, 1446]
  .map((x) => `Q${x - 36} 652 ${x - 72} 588`)
  .join('');

/** The banner mascot, drawn after the default banner so every look shares one character. */
export function BannerNodi({ holding, hat }: { holding: ReactNode; hat: ReactNode }) {
  return (
    <g>
      <circle cx="1590" cy="486" r="330" fill={WHITE} fillOpacity="0.07" />
      <circle cx="1590" cy="486" r="262" fill={WHITE} fillOpacity="0.09" />
      <Limb d="M1798 566C1842 520 1856 440 1841 356" width={34} fill={18} />
      <circle cx="1840" cy="330" r="24" fill={WHITE} stroke={INK} strokeWidth="10" />
      <circle cx="1840" cy="330" r="11" fill={BODY} />
      {holding}
      <path
        d={`M1374 588C1374 430 1462 330 1590 330S1806 430 1806 588${SCALLOPS}Z`}
        fill={BODY}
        stroke={INK}
        strokeWidth="10"
        strokeLinejoin="round"
      />
      <path
        d="M1412 500Q1420 455 1446 424"
        fill="none"
        stroke={WHITE}
        strokeWidth="13"
        strokeLinecap="round"
        opacity="0.9"
      />
      <circle cx="1455" cy="545" r="16" fill="var(--nodi-cheek)" />
      <g className="auth-season__blink">
        {[1527, 1653].map((cx) => (
          <circle key={cx} cx={cx} cy="478" r="54" fill={WHITE} stroke={INK} strokeWidth="12" />
        ))}
        {[1510, 1636].map((cx) => (
          <g key={cx}>
            <circle cx={cx} cy="486" r="24" fill={INK} />
            <circle cx={cx - 8} cy="475" r="8" fill={WHITE} />
          </g>
        ))}
      </g>
      <path
        d="M1558 550Q1587 586 1616 550"
        fill="none"
        stroke={INK}
        strokeWidth="10"
        strokeLinecap="round"
      />
      {hat}
      <Limb d="M1496 628C1446 654 1404 690 1412 736" width={30} fill={16} />
      <Hand cx={1412} cy={738} />
      <Limb d="M1676 628C1726 640 1772 660 1764 702" width={30} fill={16} />
      <Hand cx={1762} cy={704} />
    </g>
  );
}

interface Speck {
  x: number;
  y: number;
  layer: 0 | 1 | 2;
  /** Two numbers in [0, 1) for the shape's own size, turn or colour. */
  a: number;
  b: number;
}

function specks(seed: number): Speck[][] {
  const next = seeded(seed);
  return ([15, 22, 28] as const).map((count, layer) =>
    Array.from({ length: count }, () => ({
      x: Math.round(next() * 1920),
      y: Math.round(next() * 1080),
      layer: layer as Speck['layer'],
      a: next(),
      b: next(),
    })),
  );
}

/**
 * Three layers of falling things, each drawn twice one screen apart so the loop has no seam. The
 * middle lane is marked, so the wide layout can clear it from behind the greeting.
 */
export function Falling({ seed, shape }: { seed: number; shape: (speck: Speck) => ReactNode }) {
  return specks(seed).map((layer, index) => {
    const drawn = layer.map((speck, at) => (
      <g key={at} className={speck.x > 780 && speck.x < 1372 ? 'auth-season__mid' : undefined}>
        {shape(speck)}
      </g>
    ));
    return (
      <g key={index} className={`auth-season__fall auth-season__fall--${index + 1}`}>
        <g>{drawn}</g>
        <g transform="translate(0 -1080)">{drawn}</g>
      </g>
    );
  });
}
