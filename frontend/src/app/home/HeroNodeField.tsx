import { FileText, FilmStrip, Sparkle, Translate, type Icon } from '@phosphor-icons/react';
import { useCallback, useEffect, useRef, useState, type PointerEvent, type RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import {
  COMPACT_SIZE,
  MIN_VIEWPORT_W,
  PLAIN_H_RATIO,
  REGULAR_SIZE,
  chainPath,
  clampToZone,
  defaultLayout,
  edgePath,
  relayout,
  sizeFor,
  targetRect,
  zoneFor,
  type HeroNode,
  type NodeDims,
  type Rect,
  type Side,
  type Zone,
} from './heroNodeGeometry';
import { coverAsset, type CoverKind } from './workflowCover';

interface NodeCardSpec {
  readonly id: string;
  readonly labelKey: string;
  readonly icon: Icon;
  readonly variant: 'media' | 'plain';
  readonly cover?: CoverKind;
}

const CLUSTER_SPECS: Record<Side, readonly [NodeCardSpec, NodeCardSpec]> = {
  left: [
    {
      id: 'ad-video',
      labelKey: 'common.home.heroNodes.adVideo',
      icon: FilmStrip,
      variant: 'media',
      cover: 'ad-video',
    },
    {
      id: 'script-ai',
      labelKey: 'common.home.heroNodes.scriptAi',
      icon: Sparkle,
      variant: 'plain',
    },
  ],
  right: [
    {
      id: 'dub-video',
      labelKey: 'common.home.heroNodes.dubVideo',
      icon: Translate,
      variant: 'media',
      cover: 'dub-video',
    },
    {
      id: 'cv-score',
      labelKey: 'common.home.heroNodes.cvScore',
      icon: FileText,
      variant: 'plain',
    },
  ],
};

interface SideGeometry {
  zone: Zone;
  size: 'regular' | 'compact';
  dims: [NodeDims, NodeDims];
}

interface LayoutState {
  target: Rect;
  left: SideGeometry | null;
  right: SideGeometry | null;
}

function dimsForSide(size: 'regular' | 'compact'): [NodeDims, NodeDims] {
  const base = size === 'regular' ? REGULAR_SIZE : COMPACT_SIZE;
  return [base, { w: base.w, h: Math.round(base.h * PLAIN_H_RATIO) }];
}

function initialNodes(side: Side, geo: SideGeometry | null): HeroNode[] {
  if (!geo) return [];
  return defaultLayout(side, geo.zone, geo.dims).map((pt) => ({ ...pt, dragged: false }));
}

interface HeroNodeFieldProps {
  readonly heroRef: RefObject<HTMLElement>;
  readonly targetRef: RefObject<HTMLDivElement>;
}

export function HeroNodeField({ heroRef, targetRef }: HeroNodeFieldProps) {
  const { t } = useTranslation();
  const [layout, setLayout] = useState<LayoutState | null>(null);
  const [nodesBySide, setNodesBySide] = useState<Record<Side, HeroNode[]>>({
    left: [],
    right: [],
  });
  const [dragging, setDragging] = useState<{ side: Side; index: number } | null>(null);
  const dragOrigin = useRef<{
    side: Side;
    index: number;
    startX: number;
    startY: number;
    nodeX: number;
    nodeY: number;
  } | null>(null);

  const measure = useCallback(() => {
    const heroEl = heroRef.current;
    const targetEl = targetRef.current;
    if (!heroEl || !targetEl || window.innerWidth < MIN_VIEWPORT_W) {
      setLayout(null);
      return;
    }
    const heroRect = heroEl.getBoundingClientRect();
    const tRect = targetEl.getBoundingClientRect();
    if (heroRect.width === 0 || tRect.width === 0) {
      setLayout(null);
      return;
    }

    const leftZone = zoneFor('left', heroRect, tRect);
    const rightZone = zoneFor('right', heroRect, tRect);
    const left: SideGeometry | null = leftZone
      ? { zone: leftZone, size: sizeFor(leftZone), dims: dimsForSide(sizeFor(leftZone)) }
      : null;
    const right: SideGeometry | null = rightZone
      ? { zone: rightZone, size: sizeFor(rightZone), dims: dimsForSide(sizeFor(rightZone)) }
      : null;

    if (!left && !right) {
      setLayout(null);
      return;
    }

    setLayout({ target: targetRect(heroRect, tRect), left, right });
    setNodesBySide((prev) => ({
      left: left
        ? prev.left.length === 2
          ? relayout(prev.left, left.zone, left.dims, 'left')
          : initialNodes('left', left)
        : [],
      right: right
        ? prev.right.length === 2
          ? relayout(prev.right, right.zone, right.dims, 'right')
          : initialNodes('right', right)
        : [],
    }));
  }, [heroRef, targetRef]);

  useEffect(() => {
    measure();
    if (typeof ResizeObserver === 'undefined') return undefined;
    const observer = new ResizeObserver(() => measure());
    if (heroRef.current) observer.observe(heroRef.current);
    if (targetRef.current) observer.observe(targetRef.current);
    window.addEventListener('resize', measure);
    return () => {
      observer.disconnect();
      window.removeEventListener('resize', measure);
    };
  }, [heroRef, targetRef, measure]);

  if (!layout) return null;

  const onPointerDown = (event: PointerEvent<HTMLDivElement>, side: Side, index: number) => {
    const node = nodesBySide[side][index];
    if (!node) return;
    event.currentTarget.setPointerCapture?.(event.pointerId);
    dragOrigin.current = {
      side,
      index,
      startX: event.clientX,
      startY: event.clientY,
      nodeX: node.x,
      nodeY: node.y,
    };
    setDragging({ side, index });
  };

  const onPointerMove = (event: PointerEvent<HTMLDivElement>) => {
    const origin = dragOrigin.current;
    if (!origin) return;
    const geo = layout[origin.side];
    if (!geo) return;
    const dims = geo.dims[origin.index];
    if (!dims) return;
    const nextPt = clampToZone(
      {
        x: origin.nodeX + (event.clientX - origin.startX),
        y: origin.nodeY + (event.clientY - origin.startY),
        w: dims.w,
        h: dims.h,
      },
      geo.zone,
    );
    setNodesBySide((prev) => ({
      ...prev,
      [origin.side]: prev[origin.side].map((item, idx) =>
        idx === origin.index ? { ...nextPt, dragged: true } : item,
      ),
    }));
  };

  const endDrag = () => {
    dragOrigin.current = null;
    setDragging(null);
  };

  const sides: Side[] = ['left', 'right'];

  return (
    <div className="hnf" aria-hidden="true">
      <svg className="hnf-edges" aria-hidden="true">
        {sides.map((side) => {
          const geo = layout[side];
          const nodes = nodesBySide[side];
          const n0 = nodes[0];
          const n1 = nodes[1];
          const d0 = geo?.dims[0];
          const d1 = geo?.dims[1];
          if (!geo || !n0 || !n1 || !d0 || !d1) return null;
          const upper = { x: n0.x, y: n0.y, w: d0.w, h: d0.h };
          const lower = { x: n1.x, y: n1.y, w: d1.w, h: d1.h };
          return (
            <g key={side} className="hnf-edge-group" data-side={side}>
              <path className="hnf-edge hnf-edge--chain" d={chainPath(upper, lower)} />
              <path className="hnf-edge hnf-edge--pin" d={edgePath(lower, layout.target, side)} />
            </g>
          );
        })}
      </svg>

      {sides.map((side) => {
        const geo = layout[side];
        const nodes = nodesBySide[side];
        if (!geo || nodes.length < 2) return null;
        const specs = CLUSTER_SPECS[side];

        return (
          <div key={side} className="hnf-cluster" data-side={side} data-size={geo.size}>
            {specs.map((spec, index) => {
              const node = nodes[index];
              const dims = geo.dims[index];
              if (!node || !dims) return null;
              const isDragging = dragging?.side === side && dragging.index === index;
              const IconGlyph = spec.icon;

              return (
                <div
                  key={spec.id}
                  className="hnf-node"
                  data-variant={spec.variant}
                  data-dragging={isDragging ? 'true' : undefined}
                  style={{
                    width: dims.w,
                    height: dims.h,
                    transform: `translate3d(${node.x}px, ${node.y}px, 0)`,
                  }}
                  onPointerDown={(e) => onPointerDown(e, side, index)}
                  onPointerMove={onPointerMove}
                  onPointerUp={endDrag}
                  onPointerCancel={endDrag}
                >
                  <div className="hnf-node-body">
                    {spec.cover && (
                      <div className="hnf-media">
                        <img src={coverAsset(spec.cover)} alt="" loading="lazy" />
                      </div>
                    )}
                    <div className="hnf-node-row">
                      <span className="hnf-node-mark">
                        <IconGlyph size={16} aria-hidden="true" />
                      </span>
                      <span className="hnf-node-label">{t(spec.labelKey)}</span>
                    </div>
                  </div>
                </div>
              );
            })}
          </div>
        );
      })}
    </div>
  );
}
