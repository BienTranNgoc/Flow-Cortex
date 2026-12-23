export type Side = 'left' | 'right';

export interface Point {
  x: number;
  y: number;
}

export interface Rect {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

export interface Zone {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

export interface Box {
  x: number;
  y: number;
  w: number;
  h: number;
}

export interface NodeDims {
  w: number;
  h: number;
}

export interface HeroNode extends Point {
  dragged: boolean;
}

export const MIN_VIEWPORT_W = 1024;
export const MIN_ZONE_W = 128;
export const REGULAR_SIZE: NodeDims = { w: 150, h: 120 };
export const COMPACT_SIZE: NodeDims = { w: 120, h: 100 };
export const PLAIN_H_RATIO = 0.6;
export const EDGE_PAD = 16;
export const GUTTER = 24;
export const COMPOSER_CLEAR = 24;
export const PIN_INSET_Y = 20;

const DEFAULT_PCT: readonly [number, number][] = [
  [0.2, 0.08],
  [0.58, 0.88],
];

const clamp = (v: number, lo: number, hi: number): number => Math.min(Math.max(v, lo), hi);
const round = (v: number): number => Math.round(v * 10) / 10;

export function zoneFor(side: Side, hero: Rect, target: Rect): Zone | null {
  const top = EDGE_PAD;
  const bottom = hero.bottom - hero.top - EDGE_PAD;
  const left = side === 'left' ? EDGE_PAD : target.right - hero.left + COMPOSER_CLEAR;
  const right =
    side === 'left' ? target.left - hero.left - GUTTER : hero.right - hero.left - EDGE_PAD;
  if (right - left < MIN_ZONE_W) return null;
  if (bottom - top < COMPACT_SIZE.h * 2 + 8) return null;
  return { left, top, right, bottom };
}

export function targetRect(hero: Rect, target: Rect): Rect {
  return {
    left: target.left - hero.left,
    top: target.top - hero.top,
    right: target.right - hero.left,
    bottom: target.bottom - hero.top,
  };
}

export function sizeFor(zone: Zone): 'regular' | 'compact' {
  const wide = zone.right - zone.left >= REGULAR_SIZE.w + 24;
  const tall = zone.bottom - zone.top >= REGULAR_SIZE.h * 2 + 24;
  return wide && tall ? 'regular' : 'compact';
}

export function clampToZone(box: Box, zone: Zone): Point {
  const maxX = Math.max(zone.left, zone.right - box.w);
  const maxY = Math.max(zone.top, zone.bottom - box.h);
  return {
    x: clamp(box.x, zone.left, maxX),
    y: clamp(box.y, zone.top, maxY),
  };
}

export function edgePath(node: Box, target: Rect, side: Side): string {
  const nodeCy = node.y + node.h / 2;
  const pinY = clamp(nodeCy, target.top + PIN_INSET_Y, target.bottom - PIN_INSET_Y);
  const [sx, sy, tx, ty] =
    side === 'left'
      ? [node.x + node.w, nodeCy, target.left, pinY]
      : [target.right, pinY, node.x, nodeCy];
  const dx = Math.abs(tx - sx) * 0.5;
  return `M ${round(sx)} ${round(sy)} C ${round(sx + dx)} ${round(sy)}, ${round(tx - dx)} ${round(ty)}, ${round(tx)} ${round(ty)}`;
}

export function chainPath(upper: Box, lower: Box): string {
  const sx = upper.x + upper.w / 2;
  const sy = upper.y + upper.h;
  const tx = lower.x + lower.w / 2;
  const ty = lower.y;
  const dy = (ty - sy) * 0.5;
  return `M ${round(sx)} ${round(sy)} C ${round(sx)} ${round(sy + dy)}, ${round(tx)} ${round(ty - dy)}, ${round(tx)} ${round(ty)}`;
}

const FALLBACK_DIMS: NodeDims = { w: 156, h: 48 };

export function defaultLayout(side: Side, zone: Zone, dims: readonly NodeDims[]): Point[] {
  return DEFAULT_PCT.map(([px, py], i) => {
    const { w, h } = dims[i] ?? dims[0] ?? FALLBACK_DIMS;
    const freeX = Math.max(0, zone.right - zone.left - w);
    const freeY = Math.max(0, zone.bottom - zone.top - h);
    return {
      x: side === 'left' ? zone.left + px * freeX : zone.right - w - px * freeX,
      y: zone.top + py * freeY,
    };
  });
}

export function relayout(
  nodes: readonly HeroNode[],
  zone: Zone,
  dims: readonly NodeDims[],
  side: Side = 'left',
): HeroNode[] {
  const defaults = defaultLayout(side, zone, dims);
  return nodes.map((node, i) => {
    const dim = dims[i] ?? dims[0] ?? FALLBACK_DIMS;
    const box: Box = { x: node.x, y: node.y, w: dim.w, h: dim.h };
    return node.dragged
      ? { ...clampToZone(box, zone), dragged: true }
      : { ...(defaults[i] ?? clampToZone(box, zone)), dragged: false };
  });
}
