import { INK, seeded } from './palette';
import { BannerNodi, Falling } from './shared';

const DEEP = 'var(--auth-tet-deep)';
const GOLD = 'var(--auth-tet-gold)';
const GOLD_LIGHT = 'var(--auth-tet-gold-light)';
const GOLD_DEEP = 'var(--auth-tet-gold-deep)';
const LANTERN = 'var(--auth-tet-lantern)';
const PINE = 'var(--auth-tet-pine)';
const PINE_LIGHT = 'var(--auth-tet-pine-light)';
const WOOD = 'var(--auth-tet-wood)';
const DAO = 'var(--auth-tet-dao)';

/** Petal colours (alternating) and heart of the two new-year blossoms. */
const BLOSSOM = {
  mai: [GOLD, GOLD_LIGHT, LANTERN],
  dao: [DAO, 'var(--auth-tet-dao-light)', 'var(--auth-tet-dao-heart)'],
} as const;

function Flower(props: {
  x: number;
  y: number;
  scale: number;
  kind: keyof typeof BLOSSOM;
  turn?: number;
}) {
  const { x, y, scale, kind, turn = 0 } = props;
  const [petal, light, heart] = BLOSSOM[kind];
  return (
    <g transform={`translate(${x} ${y}) rotate(${turn}) scale(${scale})`}>
      {[0, 1, 2, 3, 4].map((at) => (
        <ellipse
          key={at}
          cx="0"
          cy="-11"
          rx="8"
          ry="10"
          fill={at % 2 ? light : petal}
          transform={`rotate(${at * 72})`}
        />
      ))}
      <circle r="4.5" fill={heart} />
      <circle cx="0" cy="-7" r="1.4" fill={heart} />
      <circle cx="6.5" cy="-2" r="1.4" fill={heart} />
      <circle cx="-6.5" cy="-2" r="1.4" fill={heart} />
    </g>
  );
}

const khanBig = (
  <g strokeLinejoin="round" strokeLinecap="round">
    <path
      d="M1444 408C1444 290 1512 246 1590 246S1736 290 1736 408C1700 352 1480 352 1444 408Z"
      fill={LANTERN}
      stroke={INK}
      strokeWidth="9"
    />
    <g fill="none" stroke={GOLD_LIGHT} strokeWidth="6">
      <path d="M1464 366C1484 306 1534 288 1590 288S1696 306 1716 366" />
      <path d="M1488 312C1512 278 1548 266 1590 266S1668 278 1692 312" />
    </g>
    <Flower x={1590} y={312} scale={2.3} kind="mai" />
  </g>
);

const envelope = (
  <g>
    <g transform="rotate(-6 1590 740)">
      <rect
        x="1432"
        y="640"
        width="318"
        height="204"
        rx="16"
        fill={LANTERN}
        stroke={INK}
        strokeWidth="10"
      />
      <rect
        x="1446"
        y="654"
        width="290"
        height="176"
        rx="8"
        fill="none"
        stroke={GOLD}
        strokeWidth="5"
      />
      <path d="M1446 656L1591 742L1736 656" fill="none" stroke={GOLD} strokeWidth="5" />
      <circle cx="1591" cy="752" r="44" fill={DEEP} stroke={GOLD} strokeWidth="6" />
    </g>
    <Flower x={1592} y={752} scale={1.7} kind="mai" turn={10} />
  </g>
);

function Lantern({
  x,
  drop,
  scale,
  late,
}: {
  x: number;
  drop: number;
  scale: number;
  late?: boolean;
}) {
  return (
    <g className={late ? 'auth-season__sway auth-season__sway--late' : 'auth-season__sway'}>
      <path d={`M${x} -20V${drop}`} stroke={GOLD} strokeWidth="4" />
      <g transform={`translate(${x} ${drop}) scale(${scale})`}>
        <rect x="-26" y="-4" width="52" height="14" rx="4" fill={GOLD} />
        <ellipse cy="54" rx="66" ry="50" fill={LANTERN} />
        <path
          d="M0 4V104M-34 12Q-60 54-34 97M34 12Q60 54 34 97"
          fill="none"
          stroke={GOLD}
          strokeWidth="3.5"
        />
        <rect x="-26" y="99" width="52" height="13" rx="4" fill={GOLD} />
        <path
          d="M-12 112V160M0 112V172M12 112V160"
          stroke={GOLD_LIGHT}
          strokeWidth="5"
          strokeLinecap="round"
        />
      </g>
    </g>
  );
}

const BLOOMS = [
  [-150, -150],
  [-118, -188],
  [-84, -150],
  [-96, -226],
  [-52, -206],
  [-20, -168],
  [-30, -250],
  [14, -222],
  [34, -276],
  [58, -190],
  [92, -230],
  [118, -168],
  [142, -204],
  [84, -148],
  [-134, -112],
  [152, -138],
  [8, -186],
  [-62, -262],
] as const;

function MaiTree() {
  const next = seeded(77);
  return (
    <g transform="translate(1060 960)">
      <g fill="none" stroke={WOOD} strokeLinecap="round">
        <path strokeWidth="17" d="M0 0C-8-50 12-80 2-130" />
        <path
          strokeWidth="9"
          d="M2-88C-50-110-90-120-146-148M4-104C44-130 90-130 146-158M2-126C-20-170-40-190-52-240M2-126C20-170 24-220 36-268M-60-120C-80-160-90-190-96-220M66-128C86-160 90-190 94-222"
        />
      </g>
      {BLOOMS.map(([x, y], index) => (
        <Flower
          key={index}
          x={x}
          y={y}
          scale={1.05 + next() * 0.5}
          kind={index % 5 === 4 ? 'dao' : 'mai'}
          turn={next() * 70}
        />
      ))}
      {BLOOMS.filter((_, index) => index % 2).map(([x, y], index) => (
        <circle key={index} cx={x + 24} cy={y + 16} r="5" fill={GOLD} />
      ))}
      <path d="M-62 0H62L48 74Q0 86-48 74Z" fill={DEEP} stroke={GOLD} strokeWidth="5" />
      <rect x="-70" y="-14" width="140" height="22" rx="6" fill={GOLD} />
      <Flower x={0} y={42} scale={0.9} kind="mai" />
    </g>
  );
}

/** Two stacked square new-year cakes, tied with their strings. */
function BanhChung({ x, y }: { x: number; y: number }) {
  return (
    <g transform={`translate(${x} ${y})`}>
      <rect x="-52" y="-40" width="104" height="58" rx="6" fill={PINE} />
      <path d="M-18-40V18M18-40V18M-52-12H52" stroke={GOLD_LIGHT} strokeWidth="5" />
      <rect x="-46" y="-92" width="92" height="52" rx="6" fill={PINE_LIGHT} />
      <path d="M-15-92V-40M15-92V-40M-46-66H46" stroke={GOLD_LIGHT} strokeWidth="5" />
    </g>
  );
}

const HILL = 'M0 900Q300 820 640 880T1300 880T1920 850V1080H0Z';
const WAVE_CENTRES = [
  [60, 60],
  [0, 30],
  [120, 30],
  [0, 90],
  [120, 90],
] as const;

export function Stage() {
  return (
    <svg className="auth-stage__art auth-season__art" viewBox="0 0 1920 1080" aria-hidden="true">
      <defs>
        <linearGradient id="auth-tet-sky" x1="0" y1="0" x2="0.25" y2="1">
          <stop offset="0" stopColor={DEEP} />
          <stop offset="1" stopColor="var(--auth-tet-red)" />
        </linearGradient>
        <pattern id="auth-tet-waves" width="120" height="60" patternUnits="userSpaceOnUse">
          <g fill="none" stroke={GOLD} strokeWidth="2.5">
            {WAVE_CENTRES.flatMap(([cx, cy]) =>
              [58, 42, 26].map((r) => <circle key={`${cx}-${cy}-${r}`} cx={cx} cy={cy} r={r} />),
            )}
          </g>
        </pattern>
      </defs>
      <rect width="1920" height="1080" fill="url(#auth-tet-sky)" />
      <Falling
        seed={23}
        shape={({ x, y, layer, a, b }) => (
          <path
            d="M0-9C8-6 8 6 0 10C-8 6-8-6 0-9Z"
            transform={`translate(${x} ${y}) rotate(${Math.round(a * 360)}) scale(${(1.38 - layer * 0.32).toFixed(2)})`}
            fill={b > 0.45 ? DAO : GOLD}
            fillOpacity={[1, 0.85, 0.7][layer]}
          />
        )}
      />
      <path d={HILL} fill={DEEP} />
      <path d={HILL} fill="url(#auth-tet-waves)" opacity="0.34" />
      <path d="M0 1022Q480 966 960 1016T1920 1000V1080H0Z" fill={GOLD} />
      <Lantern x={1478} drop={84} scale={0.9} />
      <Lantern x={1716} drop={112} scale={0.72} late />
      <MaiTree />
      <BanhChung x={1250} y={1000} />
      <BanhChung x={850} y={1004} />
      <BannerNodi holding={envelope} hat={khanBig} />
    </svg>
  );
}

export function Edge() {
  return (
    <>
      <svg className="auth-deco auth-deco--edge" aria-hidden="true">
        <defs>
          <pattern id="auth-tet-garland" width="112" height="32" patternUnits="userSpaceOnUse">
            <path d="M0 9Q28 17 56 9T112 9" fill="none" stroke={GOLD_DEEP} strokeWidth="2.5" />
            <g transform="translate(28 11)">
              <path d="M-5 0h10v3H-5ZM-5 13h10v2H-5Z" fill={GOLD_DEEP} />
              <ellipse cy="8" rx="9" ry="6" fill={LANTERN} />
              <path d="M-2 15v4M2 15v4" stroke={GOLD_DEEP} strokeWidth="1.6" />
            </g>
            <Flower x={84} y={12} scale={0.46} kind="mai" />
          </pattern>
        </defs>
        <rect width="100%" height="32" fill="url(#auth-tet-garland)" />
      </svg>
      <svg className="auth-deco auth-deco--corner" viewBox="0 0 200 170" aria-hidden="true">
        <g fill="none" stroke={WOOD} strokeLinecap="round">
          <path strokeWidth="7" d="M12 158C13 130 14 110 24 88" />
          <path strokeWidth="7" d="M24 88C31 72 42 60 58 50" />
          <path strokeWidth="5" d="M58 50C94 32 130 40 176 30" />
          <path strokeWidth="5" d="M58 50C62 34 72 20 88 10" />
          <path strokeWidth="5" d="M20 98C8 84 6 70 8 52" />
        </g>
        <Flower x={17} y={122} scale={1} kind="dao" turn={20} />
        <Flower x={24} y={84} scale={1.15} kind="dao" turn={50} />
        <Flower x={54} y={52} scale={1.35} kind="dao" />
        <Flower x={9} y={54} scale={0.85} kind="dao" turn={10} />
        <Flower x={92} y={38} scale={1.05} kind="dao" turn={34} />
        <Flower x={86} y={11} scale={0.8} kind="dao" turn={60} />
        <Flower x={130} y={37} scale={0.85} kind="dao" turn={15} />
        <circle cx="154" cy="32" r="5" fill={DAO} />
        <circle cx="176" cy="29" r="4" fill={DAO} />
        <circle cx="34" cy="60" r="4.5" fill={DAO} />
        <circle cx="12" cy="144" r="4.5" fill={DAO} />
      </svg>
    </>
  );
}

export function Hat() {
  return (
    <g>
      <path
        d="M23 46C23 18 38 9 55 9S87 18 87 46C78 34 32 34 23 46Z"
        fill={LANTERN}
        stroke={INK}
        strokeWidth="3.6"
        strokeLinejoin="round"
      />
      <path
        d="M29 34C34 22 44 19 55 19S76 22 81 34"
        fill="none"
        stroke={GOLD_LIGHT}
        strokeWidth="2.6"
      />
      <Flower x={55} y={23} scale={0.62} kind="mai" />
    </g>
  );
}
