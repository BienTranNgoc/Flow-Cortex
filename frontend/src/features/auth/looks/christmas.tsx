import { INK, seeded, WHITE } from './palette';
import { BannerNodi, Falling } from './shared';

const RED = 'var(--auth-noel-red)';
const RED_DEEP = 'var(--auth-noel-red-deep)';
const GOLD = 'var(--auth-noel-gold)';
const PINE = 'var(--auth-noel-pine)';
const PINE_DEEP = 'var(--auth-noel-pine-deep)';
const PINE_LIGHT = 'var(--auth-noel-pine-light)';

const BAUBLES = [RED, GOLD, 'var(--nodi-body)', WHITE];
const BAUBLE_SPOTS = [
  [-26, -112],
  [18, -126],
  [-44, -62],
  [2, -72],
  [46, -58],
  [-58, -14],
  [-16, -22],
  [30, -12],
  [66, -20],
  [4, -166],
] as const;

function Tree({ x, y, scale, seed }: { x: number; y: number; scale: number; seed: number }) {
  const next = seeded(seed);
  return (
    <g transform={`translate(${x} ${y}) scale(${scale})`}>
      <rect x="-11" y="0" width="22" height="30" fill="var(--auth-noel-wood)" />
      <path d="M0-150L88 4Q0 26-88 4Z" fill={PINE_DEEP} />
      <path d="M0-186L68-66Q0-48-68-66Z" fill={PINE} />
      <path d="M0-222L48-124Q0-108-48-124Z" fill={PINE_LIGHT} />
      <path
        d="M0-222L20-181Q0-168-20-181ZM-68-66L-52-94Q-30-76-20-84Q-26-60-68-66ZM68-66L50-98Q40-84 26-88Q36-62 68-66Z"
        fill={WHITE}
      />
      {BAUBLE_SPOTS.map(([cx, cy], index) => (
        <circle
          key={index}
          className={`auth-season__twinkle--${(index % 2) + 1}`}
          cx={cx}
          cy={cy}
          r={6 + next() * 2}
          fill={BAUBLES[index % 4]}
        />
      ))}
      <path d="M0-246l7 15 16 2-12 11 3 16-14-8-14 8 3-16-12-11 16-2Z" fill={GOLD} />
    </g>
  );
}

function Parcel(props: {
  x: number;
  y: number;
  width: number;
  height: number;
  fill: string;
  band: string;
}) {
  const { x, y, width, height, fill, band } = props;
  return (
    <g>
      <rect x={x} y={y} width={width} height={height} rx="5" fill={fill} />
      <rect x={x + width / 2 - 6} y={y} width="12" height={height} fill={band} />
      <path d={`M${x + width / 2} ${y}c-22-26-34-8 0 0c22-26 34-8 0 0Z`} fill={band} />
    </g>
  );
}

const santaBig = (
  <g stroke={INK} strokeWidth="9" strokeLinejoin="round">
    <path
      d="M1706 372C1704 262 1636 176 1544 184C1478 190 1438 232 1424 306C1456 278 1488 288 1480 382Z"
      fill={RED}
    />
    <path
      d="M1540 226C1500 238 1478 262 1470 290"
      fill="none"
      stroke={RED_DEEP}
      strokeWidth="7"
      strokeLinecap="round"
    />
    <rect
      x="1458"
      y="352"
      width="268"
      height="54"
      rx="27"
      fill={WHITE}
      transform="rotate(-3 1590 380)"
    />
    <circle cx="1428" cy="324" r="28" fill={WHITE} />
  </g>
);

const gift = (
  <g transform="rotate(-6 1590 740)">
    <rect x="1432" y="650" width="318" height="180" rx="16" fill={RED} />
    <rect x="1564" y="650" width="54" height="180" fill={GOLD} />
    <rect x="1432" y="716" width="318" height="36" fill={GOLD} />
    <rect
      x="1432"
      y="650"
      width="318"
      height="180"
      rx="16"
      fill="none"
      stroke={INK}
      strokeWidth="10"
    />
    <path
      d="M1591 736C1550 690 1510 700 1520 734S1562 770 1591 736C1620 690 1672 700 1662 734S1620 770 1591 736Z"
      fill="var(--auth-noel-gold-light)"
      stroke={INK}
      strokeWidth="8"
      strokeLinejoin="round"
    />
  </g>
);

export function Stage() {
  return (
    <svg className="auth-stage__art auth-season__art" viewBox="0 0 1920 1080" aria-hidden="true">
      <defs>
        <linearGradient id="auth-noel-sky" x1="0" y1="0" x2="0.3" y2="1">
          <stop offset="0" stopColor="var(--auth-noel-night)" />
          <stop offset="1" stopColor="var(--auth-noel-dusk)" />
        </linearGradient>
      </defs>
      <rect width="1920" height="1080" fill="url(#auth-noel-sky)" />
      <path d="M0 860Q260 760 560 850T1180 830T1920 800V1080H0Z" fill={WHITE} fillOpacity="0.16" />
      <Tree x={120} y={930} scale={1.1} seed={5} />
      <Tree x={840} y={900} scale={0.86} seed={9} />
      <Tree x={1015} y={930} scale={1.12} seed={3} />
      <Tree x={1190} y={905} scale={0.8} seed={7} />
      <Falling
        seed={11}
        shape={({ x, y, layer, a }) => (
          <circle
            cx={x}
            cy={y}
            r={(6 - layer * 2 + a * 2).toFixed(1)}
            fill={WHITE}
            fillOpacity={[0.95, 0.8, 0.6][layer]}
          />
        )}
      />
      <path d="M0 950Q330 868 720 930T1400 916T1920 938V1080H0Z" fill="var(--auth-noel-snow)" />
      <path d="M0 1010Q420 940 900 1000T1920 990V1080H0Z" fill={WHITE} />
      <Parcel x={884} y={902} width={58} height={46} fill={RED} band={GOLD} />
      <Parcel x={1094} y={896} width={74} height={56} fill="var(--nodi-port)" band={WHITE} />
      <Parcel x={1146} y={918} width={48} height={38} fill={GOLD} band={RED} />
      <BannerNodi holding={gift} hat={santaBig} />
    </svg>
  );
}

function Bulb({ x, fill }: { x: number; fill: string }) {
  return (
    <g>
      <path d={`M${x - 3} 14h6v4h-6Z`} fill={PINE_DEEP} />
      <path
        d={`M${x} 29C${x - 7} 27 ${x - 6} 18 ${x} 17C${x + 6} 18 ${x + 7} 27 ${x} 29Z`}
        fill={fill}
      />
    </g>
  );
}

/** A pine twig: a stem from (x, y) at `angle`, with needles getting shorter towards the tip. */
function Sprig({ x, y, angle, length }: { x: number; y: number; angle: number; length: number }) {
  const needles = Array.from({ length: Math.ceil((length - 4) / 5) }, (_, at) => 4 + at * 5);
  return (
    <g
      fill="none"
      strokeWidth="3"
      strokeLinecap="round"
      transform={`translate(${x} ${y}) rotate(${angle})`}
    >
      <path d={`M0 0H${length}`} stroke={PINE_DEEP} />
      {needles.map((at) => {
        const size = 15 - (at / length) * 8;
        return (
          <path
            key={at}
            d={`M${at} 0l${size * 0.7} ${-size}M${at} 0l${size * 0.7} ${size}`}
            stroke={(at / 5) % 2 < 1 ? PINE : PINE_LIGHT}
          />
        );
      })}
    </g>
  );
}

function Ornament({ x, y, r, fill }: { x: number; y: number; r: number; fill: string }) {
  return (
    <g>
      <path d={`M${x} ${y - r - 16}V${y - r}`} stroke={GOLD} strokeWidth="2" />
      <rect x={x - r * 0.28} y={y - r - 5} width={r * 0.56} height="7" rx="2" fill={GOLD} />
      <circle cx={x} cy={y} r={r} fill={fill} />
      <path
        d={`M${x - r * 0.55} ${y - r * 0.1}A${r * 0.6} ${r * 0.6} 0 0 1 ${x} ${y - r * 0.6}`}
        fill="none"
        stroke={WHITE}
        strokeOpacity="0.75"
        strokeWidth={r * 0.16}
        strokeLinecap="round"
      />
    </g>
  );
}

export function Edge() {
  return (
    <>
      <svg className="auth-deco auth-deco--edge" aria-hidden="true">
        <defs>
          <pattern id="auth-noel-wire" width="120" height="32" patternUnits="userSpaceOnUse">
            <path d="M0 9Q30 0 60 9T120 9V13H0Z" fill={WHITE} />
            <path d="M0 11Q30 21 60 11T120 11" fill="none" stroke={PINE_DEEP} strokeWidth="2.5" />
          </pattern>
          <pattern id="auth-noel-lamps-1" width="120" height="32" patternUnits="userSpaceOnUse">
            <Bulb x={18} fill={RED} />
            <Bulb x={78} fill="var(--auth-noel-lamp-green)" />
          </pattern>
          <pattern id="auth-noel-lamps-2" width="120" height="32" patternUnits="userSpaceOnUse">
            <Bulb x={45} fill={GOLD} />
            <Bulb x={105} fill="var(--auth-noel-lamp-blue)" />
          </pattern>
        </defs>
        <rect width="100%" height="32" fill="url(#auth-noel-wire)" />
        <rect
          className="auth-season__twinkle--1"
          width="100%"
          height="32"
          fill="url(#auth-noel-lamps-1)"
        />
        <rect
          className="auth-season__twinkle--2"
          width="100%"
          height="32"
          fill="url(#auth-noel-lamps-2)"
        />
      </svg>
      <svg className="auth-deco auth-deco--corner" viewBox="0 0 200 170" aria-hidden="true">
        <Sprig x={46} y={60} angle={-168} length={44} />
        <Sprig x={46} y={60} angle={-128} length={44} />
        <Sprig x={46} y={58} angle={-80} length={40} />
        <Sprig x={46} y={60} angle={-36} length={56} />
        <Sprig x={46} y={62} angle={-6} length={84} />
        <Sprig x={38} y={64} angle={104} length={60} />
        <Sprig x={38} y={64} angle={78} length={34} />
        <Ornament x={18} y={122} r={14} fill={RED} />
        <Ornament x={84} y={34} r={11} fill={GOLD} />
        <path d="M46 60C26 34 4 44 12 58S34 72 46 60C62 30 92 36 84 54S62 74 46 60Z" fill={RED} />
        <circle cx="46" cy="60" r="8" fill={RED_DEEP} />
      </svg>
    </>
  );
}

export function Hat() {
  return (
    <g stroke={INK} strokeWidth="3.6" strokeLinejoin="round">
      <path d="M82 36C82 14 66 0 47 3C30 6 20 14 16 28C26 21 33 24 30 38Z" fill={RED} />
      <rect
        x="25"
        y="31"
        width="62"
        height="13"
        rx="6.5"
        fill={WHITE}
        transform="rotate(-3 55 37)"
      />
      <circle cx="15" cy="30" r="6.5" fill={WHITE} />
    </g>
  );
}
