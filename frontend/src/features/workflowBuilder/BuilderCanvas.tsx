import {
  applyNodeChanges,
  Background,
  BackgroundVariant,
  ReactFlow,
  ReactFlowProvider,
  useReactFlow,
  useStore,
  type Connection,
  type EdgeTypes,
  type Node,
  type NodeChange,
  type NodeTypes,
} from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import {
  useCallback,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type RefObject,
} from 'react';
import { useTranslation } from 'react-i18next';
import type { WorkflowGraphResponse } from '@flow-cortex/api-client';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import {
  FIT_PADDING,
  MAX_ZOOM,
  MIN_ZOOM,
  NODE_PITCH,
  NODE_WIDTH,
  initialView,
  panIntoView,
} from '../workflow/runCanvasModel';
import { BuilderEdge, type BuilderFlowEdge } from './BuilderEdge';
import {
  NODE_HEIGHT,
  canvasBox,
  canvasExtent,
  canvasModel,
  nodeLabel,
  stepBox,
  type BuilderCanvasModel,
} from './builderCanvasModel';
import { CanvasContext, type CanvasContextValue, type NodeInfo } from './canvasContext';
import { viewDuration } from './canvasMotion';
import { EdgeLegend, ProblemSummary, ZoomControls } from './CanvasChrome';
import { stepTypeLabel } from './stepCatalog';
import { StepNode } from './StepNode';
import { useKeydownOnRef } from './useKeydownListener';
import { useWorkflowGraph } from './useWorkflowGraph';
import './BuilderCanvas.css';

const NODE_TYPES = { step: StepNode } satisfies NodeTypes;
const EDGE_TYPES = { builder: BuilderEdge } satisfies EdgeTypes;
/** "Fit" frames every node, so it may go below the zoom floor a member reaches by hand. */
const FIT_MIN_ZOOM = 0.01;
/** How long focus is held on a moved node while the reorder settles. */
const SETTLE_MS = 250;
const NO_BREAK_SPACE = ' ';

export interface BuilderCanvasProps {
  readonly workflowId: string;
  /** The order the page already shows while a reorder is in flight. */
  readonly orderIds: readonly string[] | null;
  readonly selectedId: string | null;
  readonly onSelect: (stepId: string) => void;
  /** Moves a step one place; resolves once the write has settled. */
  readonly onMove: (index: number, direction: -1 | 1) => Promise<void>;
  readonly onDeleteStep: (stepId: string) => void;
  /** Opens "Reads from" for the step. */
  readonly onReadsFrom: (stepId: string) => void;
  /** Makes `target` read `source`; the canvas has already checked that source comes first. */
  readonly onConnect: (sourceId: string, targetId: string) => void;
  /** Sends the sequence a drag ended on. */
  readonly onReorder: (stepIds: string[]) => void;
  /** Opens the palette to add a step that takes `position`. */
  readonly onInsert: (position: number) => void;
  /** Adds a copy of the step right after it. */
  readonly onDuplicateStep: (stepId: string) => void;
}

function nodeButton(root: ParentNode | null, stepId: string): HTMLElement | null {
  return (
    Array.from(root?.querySelectorAll<HTMLElement>('[data-node-for]') ?? []).find(
      (button) => button.dataset['nodeFor'] === stepId,
    ) ?? null
  );
}

function flowNode(id: string, position: { x: number; y: number }): Node {
  return {
    id,
    type: 'step',
    position,
    data: {},
    width: NODE_WIDTH,
    height: NODE_HEIGHT,
    draggable: true,
    selectable: false,
    focusable: false,
    deletable: false,
  };
}

/** The nodes of `model`, keeping the measured size React Flow stored on the ones already drawn. */
function syncNodes(current: readonly Node[], model: BuilderCanvasModel): Node[] {
  return model.steps.map((step) => {
    const existing = current.find((node) => node.id === step.id);
    return existing
      ? { ...existing, position: step.position, dragging: false }
      : flowNode(step.id, step.position);
  });
}

function resetScroll(element: HTMLElement) {
  element.scrollTop = 0;
  element.scrollLeft = 0;
}

/**
 * A reorder can move the focused node in the DOM, which drops focus to the body; while one is in
 * flight, focus returns to the node after every commit.
 */
function useKeepFocus(root: RefObject<HTMLElement | null>) {
  const held = useRef<string | null>(null);
  useLayoutEffect(() => {
    const id = held.current;
    if (!id) return;
    const active = document.activeElement;
    if (active && active !== document.body) return;
    nodeButton(root.current, id)?.focus();
  });
  return {
    hold: (id: string) => {
      held.current = id;
    },
    release: () => {
      held.current = null;
    },
  };
}

interface CanvasBodyProps extends BuilderCanvasProps {
  readonly graph: WorkflowGraphResponse;
}

function CanvasBody({
  graph,
  orderIds,
  selectedId,
  onSelect,
  onMove,
  onDeleteStep,
  onReadsFrom,
  onConnect,
  onReorder,
  onInsert,
  onDuplicateStep,
}: Readonly<CanvasBodyProps>) {
  const { t } = useTranslation();
  const headingId = useId();
  const hintId = useId();
  const stageRef = useRef<HTMLDivElement>(null);
  const headingRef = useRef<HTMLHeadingElement>(null);
  const { zoomIn, zoomOut, fitView, getViewport, setViewport } = useReactFlow();
  const zoom = useStore((state) => state.transform[2]);
  const width = useStore((state) => state.width);
  const height = useStore((state) => state.height);
  const keepFocus = useKeepFocus(stageRef);

  const model = useMemo(() => canvasModel(graph, orderIds), [graph, orderIds]);
  const count = model.steps.length;
  const [activeId, setActiveId] = useState<string | null>(null);
  const [nodes, setNodes] = useState<Node[]>(() => syncNodes([], model));
  const [framed, setFramed] = useState(false);
  const [message, setMessage] = useState('');

  const tabStopId =
    [activeId, selectedId].find((id) => model.steps.some((step) => step.id === id)) ??
    model.steps[0]?.id ??
    null;

  // The model is the only source of positions: a refetch or a refused drag puts every node back.
  useLayoutEffect(() => {
    setNodes((current) => syncNodes(current, model));
  }, [model]);

  const info = useMemo(
    () =>
      new Map<string, NodeInfo>(
        model.steps.map((step) => {
          const typeLabel = stepTypeLabel(t, step.node.type ?? '');
          return [
            step.id,
            {
              order: step.order,
              name: step.node.name?.trim() || typeLabel,
              typeLabel,
              remote: step.node.mode === 'remote',
              label: nodeLabel(
                { ...step.node, stepOrder: step.order },
                count,
                step.source,
                step.problems,
                t,
                step.readsData,
              ),
              problems: step.problems,
            },
          ];
        }),
      ),
    [model, count, t],
  );

  const edges = useMemo<BuilderFlowEdge[]>(
    () =>
      model.links.map((link) => ({
        id: link.id,
        type: 'builder',
        source: link.source,
        target: link.target,
        data: { kind: link.kind, span: link.span },
        selectable: false,
        focusable: false,
        deletable: false,
        ariaRole: 'presentation',
        domAttributes: { 'aria-hidden': true },
      })),
    [model],
  );

  // First framing: fit the whole graph when that stays readable, else 100% on the selected node.
  useLayoutEffect(() => {
    if (framed || width === 0 || height === 0) return;
    const whole = canvasBox(model.steps);
    const focus = model.steps.find((step) => step.id === selectedId);
    void setViewport(initialView(whole, { width, height }, focus ? stepBox(focus) : whole), {
      duration: 0,
    });
    setFramed(true);
  }, [framed, width, height, model.steps, selectedId, setViewport]);

  const announce = (text: string) =>
    setMessage((previous) => (previous === text ? text + NO_BREAK_SPACE : text));

  const focusNode = useCallback((stepId: string) => {
    nodeButton(stageRef.current, stepId)?.focus();
  }, []);

  const reveal = useCallback(
    (stepId: string) => {
      const step = model.steps.find((entry) => entry.id === stepId);
      const flow = stageRef.current?.querySelector<HTMLElement>('.react-flow');
      if (!step || !flow || flow.clientWidth === 0) return;
      // The browser scrolls the flow container to reveal a focused node; only the viewport may offset it.
      resetScroll(flow);
      requestAnimationFrame(() => resetScroll(flow));
      const viewport = getViewport();
      const next = panIntoView(stepBox(step), viewport, {
        width: flow.clientWidth,
        height: flow.clientHeight,
      });
      if (next !== viewport) void setViewport(next, { duration: viewDuration() });
    },
    [model.steps, getViewport, setViewport],
  );

  const context = useMemo<CanvasContextValue>(
    () => ({
      info,
      selectedId,
      tabStopId,
      onSelect,
      onActivate: setActiveId,
      reveal,
      onInsert,
      onDuplicate: onDuplicateStep,
    }),
    [info, selectedId, tabStopId, onSelect, reveal, onInsert, onDuplicateStep],
  );

  const onNodesChange = useCallback((changes: NodeChange[]) => {
    // A step only moves along the row; its place is its order, never a stored position.
    setNodes((current) =>
      applyNodeChanges(changes, current).map((node) =>
        node.position.y === 0 ? node : { ...node, position: { x: node.position.x, y: 0 } },
      ),
    );
  }, []);

  const onNodeDragStop = (_event: unknown, node: Node) => {
    const index = model.steps.findIndex((step) => step.id === node.id);
    const start = model.steps[index]?.position.x ?? 0;
    const target = Math.min(count - 1, Math.max(0, Math.round(node.position.x / NODE_PITCH)));
    const moved = Math.abs(node.position.x - start) >= NODE_PITCH / 2 && target !== index;
    if (!moved) {
      setNodes((current) => syncNodes(current, model));
      return;
    }
    const ids = model.steps.map((step) => step.id);
    ids.splice(index, 1);
    ids.splice(target, 0, node.id);
    // The node lands on its new place at once; a refusal puts it back when the model recomputes.
    setNodes((current) => syncNodes(current, canvasModel(graph, ids)));
    onReorder(ids);
  };

  const connect = (connection: Connection) => {
    const from = model.steps.find((step) => step.id === connection.source);
    const to = model.steps.find((step) => step.id === connection.target);
    if (!from || !to || from.id === to.id) return;
    if (from.order >= to.order) {
      announce(t('workflowBuilder.canvas.backwards'));
      return;
    }
    setMessage('');
    onConnect(from.id, to.id);
  };

  const onKeyDown = (event: KeyboardEvent) => {
    if (event.ctrlKey || event.metaKey) return;
    const stepId = (event.target as HTMLElement).closest<HTMLElement>('[data-node-for]')?.dataset[
      'nodeFor'
    ];
    const index = model.steps.findIndex((step) => step.id === stepId);
    if (!stepId || index < 0) return;

    if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
      event.preventDefault();
      arrowOnNode(stepId, index, event.key === 'ArrowLeft' ? -1 : 1, event.altKey);
      return;
    }
    if (event.altKey) return;
    if (event.key === 'Escape') headingRef.current?.focus();
    else letterOnNode(event, stepId, index);
  };

  /** An arrow on a focused node: with Alt it moves the step, alone it moves focus to the neighbour. */
  const arrowOnNode = (stepId: string, index: number, direction: -1 | 1, moveStep: boolean) => {
    if (moveStep) {
      keepFocus.hold(stepId);
      void onMove(index, direction).finally(() => window.setTimeout(keepFocus.release, SETTLE_MS));
      return;
    }
    const next = model.steps[index + direction];
    if (next) focusNode(next.id);
  };

  /** Delete, C, A and D on a focused node; any other key is left alone. */
  const letterOnNode = (event: KeyboardEvent, stepId: string, index: number) => {
    const actions: Record<string, () => void> = {
      Delete: () => onDeleteStep(stepId),
      c: () => onReadsFrom(stepId),
      a: () => onInsert(index + 2),
      d: () => onDuplicateStep(stepId),
    };
    const action = actions[event.key.length === 1 ? event.key.toLowerCase() : event.key];
    if (!action) return;
    event.preventDefault();
    action();
  };
  // A native listener keeps the stage free of a key attribute; it only acts for a focused node.
  useKeydownOnRef(stageRef, onKeyDown);

  return (
    <section className="wb-canvas" aria-labelledby={headingId} aria-describedby={hintId}>
      <h3
        id={headingId}
        ref={headingRef}
        tabIndex={-1}
        data-canvas-heading=""
        className="visually-hidden"
      >
        {t('workflowBuilder.canvas.heading')}
      </h3>
      <p id={hintId} className="visually-hidden">
        {t('workflowBuilder.canvas.hint')}
      </p>
      <ProblemSummary summary={model.summary} onGo={focusNode} />
      <output className="wb-canvas__message">{message}</output>
      <ZoomControls
        zoom={zoom}
        onZoomIn={(options) => void zoomIn(options)}
        onZoomOut={(options) => void zoomOut(options)}
        onFit={(options) =>
          void fitView({ padding: FIT_PADDING, minZoom: FIT_MIN_ZOOM, maxZoom: 1, ...options })
        }
      />
      <CanvasContext.Provider value={context}>
        {/* The keydown handler only acts for a focused node, so typing anywhere else opens nothing. */}
        <div ref={stageRef} className="wb-canvas__stage" data-framed={framed}>
          <ReactFlow
            className="wb-canvas__flow"
            nodes={nodes}
            edges={edges}
            nodeTypes={NODE_TYPES}
            edgeTypes={EDGE_TYPES}
            nodesDraggable
            nodesConnectable
            elementsSelectable={false}
            nodesFocusable={false}
            edgesFocusable={false}
            disableKeyboardA11y
            deleteKeyCode={null}
            selectionKeyCode={null}
            multiSelectionKeyCode={null}
            selectionOnDrag={false}
            connectOnClick={false}
            panOnDrag
            zoomOnScroll
            zoomOnPinch
            zoomOnDoubleClick={false}
            minZoom={MIN_ZOOM}
            maxZoom={MAX_ZOOM}
            translateExtent={canvasExtent(model.steps)}
            proOptions={{ hideAttribution: true }}
            onNodesChange={onNodesChange}
            onNodeDragStop={onNodeDragStop}
            onConnect={connect}
          >
            <Background variant={BackgroundVariant.Dots} gap={24} size={1.5} />
          </ReactFlow>
        </div>
      </CanvasContext.Provider>
      <EdgeLegend />
    </section>
  );
}

/** The workflow as nodes and edges from the graph read; loaded only when Canvas is first shown. */
export default function BuilderCanvas(props: Readonly<BuilderCanvasProps>) {
  const { t } = useTranslation();
  const graph = useWorkflowGraph(props.workflowId);

  if (graph.data === undefined) {
    if (graph.isError) {
      return (
        <StatusBlock
          kind="error"
          message={t('workflowBuilder.canvas.loadFailed')}
          action={{ label: t('workflowBuilder.canvas.retry'), onClick: () => void graph.refetch() }}
        />
      );
    }
    return (
      <BusyRegion label={t('workflowBuilder.canvas.loading')}>
        <Skeleton shape="card" count={1} />
      </BusyRegion>
    );
  }
  return (
    <ReactFlowProvider>
      <CanvasBody {...props} graph={graph.data} />
    </ReactFlowProvider>
  );
}
