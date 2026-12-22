import type { TFunction } from 'i18next';
import type {
  EdgeKind,
  Node as GraphNode,
  ProblemKind,
  WorkflowGraphResponse,
} from '@flow-cortex/api-client';
import { NODE_PITCH, NODE_WIDTH, type Box } from '../workflow/runCanvasModel';
import { stepTypeLabel } from './stepCatalog';

/** Fixed node height; with the width it lets the layout be computed before anything is measured. */
export const NODE_HEIGHT = 88;

export const PROBLEM_KINDS: readonly ProblemKind[] = [
  'MALFORMED',
  'UNKNOWN_STEP',
  'AMBIGUOUS_NAME',
  'NOT_EARLIER',
];

export interface EdgeStyle {
  readonly pattern: 'solid' | 'dashed' | 'dotted';
  /** SVG `stroke-dasharray`; empty for a solid line. */
  readonly dash: string;
  /** Key under `workflowBuilder.canvas.edge` for the label drawn on the line; none for a solid one. */
  readonly label: 'reference' | 'outputInput' | null;
}

/** Edge kinds differ by line pattern and label, never by colour alone. */
export const EDGE_STYLES: Readonly<Record<EdgeKind, EdgeStyle>> = {
  previous: { pattern: 'solid', dash: '', label: null },
  reference: { pattern: 'dashed', dash: '8 5', label: 'reference' },
  outputInput: { pattern: 'dotted', dash: '2 6', label: 'outputInput' },
};

export interface CanvasStep {
  readonly id: string;
  /** One-based position in the sequence the canvas shows. */
  readonly order: number;
  readonly position: { x: number; y: number };
  readonly node: GraphNode;
  readonly problems: readonly ProblemKind[];
  /** Order of the step this one reads through a `reference` or `outputInput` edge. */
  readonly source: number | null;
  /** The step reads neither a step nor the run input: its reference names a data-store entry. */
  readonly readsData: boolean;
}

export interface CanvasLink {
  readonly id: string;
  readonly source: string;
  readonly target: string;
  readonly kind: EdgeKind;
  readonly style: EdgeStyle;
  /** How many places the edge spans along the line of steps. */
  readonly span: number;
}

export interface ProblemSummary {
  readonly problems: number;
  readonly steps: number;
  readonly firstStepId: string | null;
  readonly firstOrder: number | null;
}

export interface BuilderCanvasModel {
  readonly steps: readonly CanvasStep[];
  readonly links: readonly CanvasLink[];
  readonly summary: ProblemSummary;
}

/** Position of a step: left to right by order, one row. */
export function stepPosition(order: number): { x: number; y: number } {
  return { x: (order - 1) * NODE_PITCH, y: 0 };
}

/**
 * The graph the server answered, laid out as a line: nothing here is stored, so two tabs never
 * disagree about where a node sits. `orderIds` is an order the page already shows (a reorder in
 * flight); it is ignored unless it names exactly the nodes of the graph.
 */
export function canvasModel(
  graph: WorkflowGraphResponse,
  orderIds: readonly string[] | null = null,
): BuilderCanvasModel {
  const bySequence = [...(graph.nodes ?? [])].sort(
    (a, b) => (a.stepOrder ?? 0) - (b.stepOrder ?? 0),
  );
  const ids = bySequence.flatMap((node) => node.id ?? []);
  const usable =
    orderIds !== null && orderIds.length === ids.length && ids.every((id) => orderIds.includes(id));
  const sequence = usable
    ? orderIds.flatMap((id) => bySequence.find((node) => node.id === id) ?? [])
    : bySequence;
  const orderOf = new Map(sequence.map((node, index) => [node.id ?? '', index + 1]));

  const problemsByStep = new Map<string, ProblemKind[]>();
  for (const problem of graph.problems ?? []) {
    if (!problem.stepId || !orderOf.has(problem.stepId)) continue;
    problemsByStep.set(problem.stepId, [
      ...(problemsByStep.get(problem.stepId) ?? []),
      problem.kind,
    ]);
  }

  const links: CanvasLink[] = (graph.edges ?? []).flatMap((edge) => {
    const from = orderOf.get(edge.fromStepId ?? '');
    const to = orderOf.get(edge.toStepId ?? '');
    if (from === undefined || to === undefined || !edge.fromStepId || !edge.toStepId) return [];
    return [
      {
        id: `${edge.fromStepId}->${edge.toStepId}:${edge.kind}`,
        source: edge.fromStepId,
        target: edge.toStepId,
        kind: edge.kind,
        style: EDGE_STYLES[edge.kind],
        span: Math.abs(to - from),
      },
    ];
  });

  const steps = sequence.map((node, index): CanvasStep => {
    const id = node.id ?? '';
    const reads = links.find(
      (link) => link.target === id && (link.kind === 'reference' || link.kind === 'outputInput'),
    );
    const problems = problemsByStep.get(id) ?? [];
    return {
      id,
      order: index + 1,
      position: stepPosition(index + 1),
      node,
      problems,
      source: reads ? (orderOf.get(reads.source) ?? null) : null,
      readsData:
        !node.readsRunInput && problems.length === 0 && !links.some((link) => link.target === id),
    };
  });

  const affected = steps.filter((step) => step.problems.length > 0);
  return {
    steps,
    links,
    summary: {
      problems: affected.reduce((sum, step) => sum + step.problems.length, 0),
      steps: affected.length,
      firstStepId: affected[0]?.id ?? null,
      firstOrder: affected[0]?.order ?? null,
    },
  };
}

/** The box every node fills, in flow coordinates: what the first framing fits. */
export function canvasBox(steps: readonly CanvasStep[]): Box {
  const last = steps.at(-1);
  return {
    x: 0,
    y: 0,
    width: last ? last.position.x + NODE_WIDTH : NODE_WIDTH,
    height: NODE_HEIGHT,
  };
}

/** The box of one node, for panning it into view. */
export function stepBox(step: CanvasStep): Box {
  return { x: step.position.x, y: step.position.y, width: NODE_WIDTH, height: NODE_HEIGHT };
}

/** How far the canvas may be panned: one pitch beyond the nodes on every side. */
export function canvasExtent(steps: readonly CanvasStep[]): [[number, number], [number, number]] {
  const lastX = steps.at(-1)?.position.x ?? 0;
  return [
    [-NODE_PITCH, -NODE_PITCH],
    [lastX + NODE_WIDTH + NODE_PITCH, NODE_PITCH],
  ];
}

const lowerFirst = (text: string) => text.charAt(0).toLocaleLowerCase() + text.slice(1);

export const problemKindText = (t: TFunction, kind: ProblemKind) =>
  t(`workflowBuilder.canvas.problemKinds.${kind}`);

/**
 * What a screen reader says for a node: "Step 2 of 5: Greet, Translate, remote, reads from step 1,
 * 1 problem: …". An unnamed step is announced by its type label alone.
 */
export function nodeLabel(
  node: Pick<GraphNode, 'name' | 'type' | 'mode' | 'readsRunInput'> & { stepOrder?: number },
  count: number,
  source: number | null,
  problems: readonly ProblemKind[],
  t: TFunction,
  readsData = false,
): string {
  const order = node.stepOrder ?? 1;
  const typeLabel = stepTypeLabel(t, node.type ?? '');
  const name = node.name?.trim();
  const parts: string[] = [name || typeLabel];
  if (name) parts.push(typeLabel);
  if (node.mode === 'remote') parts.push(t('workflowBuilder.canvas.node.remote'));
  if (source !== null) parts.push(t('workflowBuilder.canvas.node.readsFrom', { order: source }));
  else if (readsData) parts.push(t('workflowBuilder.canvas.node.readsData'));
  else if (order > 1) parts.push(t('workflowBuilder.canvas.node.readsPrevious'));
  else if (node.readsRunInput) parts.push(t('workflowBuilder.canvas.node.readsRunInput'));
  if (problems.length > 0) {
    parts.push(
      t('workflowBuilder.canvas.node.problems', {
        count: problems.length,
        kinds: problems.map((kind) => lowerFirst(problemKindText(t, kind))).join('; '),
      }),
    );
  }
  return t('workflowBuilder.canvas.node.label', { order, count, parts: parts.join(', ') });
}
