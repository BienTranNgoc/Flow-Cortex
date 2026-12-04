import type { Edge, EdgeProps } from '@xyflow/react';
import { useTranslation } from 'react-i18next';
import type { EdgeKind } from '@flow-cortex/api-client';
import { EDGE_STYLES, NODE_HEIGHT } from './builderCanvasModel';

export type BuilderFlowEdge = Edge<{ kind: EdgeKind; span: number }, 'builder'>;

/** Height of an arc above the row, so a long edge clears the nodes it passes over. */
const ARC_BASE = NODE_HEIGHT / 2 + 16;
const ARC_PER_STEP = 20;

/**
 * One edge of the graph: the next-step link is a straight solid line; a read of an earlier step or
 * of an output arcs over the row, dashed or dotted, with its name on the line.
 */
export function BuilderEdge({
  sourceX,
  sourceY,
  targetX,
  targetY,
  data,
}: Readonly<EdgeProps<BuilderFlowEdge>>) {
  const { t } = useTranslation();
  const kind = data?.kind ?? 'previous';
  const span = Math.max(1, data?.span ?? 1);
  const style = EDGE_STYLES[kind];
  const middle = (sourceX + targetX) / 2;

  if (kind === 'previous') {
    return (
      <g className="wb-edge" data-kind={kind} data-pattern={style.pattern}>
        <path className="wb-edge__line" d={`M ${sourceX},${sourceY} L ${targetX},${targetY}`} />
      </g>
    );
  }

  const apex = ARC_BASE + ARC_PER_STEP * span;
  // A quadratic curve peaks halfway to its control point, so the control point sits at twice the rise.
  const path = `M ${sourceX},${sourceY} Q ${middle},${sourceY - 2 * apex} ${targetX},${targetY}`;
  return (
    <g className="wb-edge" data-kind={kind} data-pattern={style.pattern}>
      <path className="wb-edge__line" d={path} strokeDasharray={style.dash} />
      {style.label && (
        <text className="wb-edge__label" x={middle} y={sourceY - apex - 6} textAnchor="middle">
          {t(`workflowBuilder.canvas.edge.${style.label}`)}
        </text>
      )}
    </g>
  );
}
