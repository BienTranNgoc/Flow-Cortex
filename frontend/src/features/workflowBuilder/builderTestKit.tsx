import type {
  Edge,
  Problem,
  WorkflowGraphResponse,
  WorkflowResponse,
  WorkflowStepResponse,
} from '@flow-cortex/api-client';
import type { FakeReply, RecordedCall } from '../../test/fakeApi';

/** A step as a test states it; the stub fills in the rest of the wire shape. */
export interface StepSeed {
  id: string;
  type?: string;
  name?: string;
  inputRef?: string | null;
  config?: Record<string, unknown> | null;
  mode?: 'inline' | 'remote';
}

export interface BuilderApiOptions {
  name?: string;
  owned?: boolean;
  media?: boolean;
  productVideo?: boolean;
  steps?: StepSeed[];
  /** What the graph read reports as broken; a test clears it to model a fixed reference. */
  problems?: Problem[];
  /** Answers a call instead of the stateful default; return undefined to fall through. */
  override?: (call: RecordedCall) => FakeReply | undefined | Promise<FakeReply | undefined>;
}

export interface BuilderApi {
  calls: RecordedCall[];
  state: { name: string; steps: StepSeed[]; problems: Problem[] };
}

export const WORKFLOW_PATH = '/api/v1/workflows/w1';

const STEP_PATH = /^\/api\/v1\/workflows\/w1\/steps\/([^/]+)$/;

/**
 * Replaces `fetch` with a stateful stand-in for the authoring endpoints of workflow `w1`: writes
 * change the state the next read returns, as the real server would.
 */
export function stubBuilderApi(options: BuilderApiOptions = {}): BuilderApi {
  const calls: RecordedCall[] = [];
  const state = {
    name: options.name ?? 'Caption clips',
    steps: structuredClone(options.steps ?? []),
    problems: structuredClone(options.problems ?? []),
  };
  let created = 0;

  const stepView = (seed: StepSeed, index: number): WorkflowStepResponse => ({
    id: seed.id,
    stepOrder: index + 1,
    type: seed.type ?? 'echo',
    mode: seed.mode ?? 'inline',
    ...(seed.name === undefined ? {} : { name: seed.name }),
    inputRef: seed.inputRef ?? null,
    config: (seed.config ?? null) as unknown as string | null,
  });
  const view = (): WorkflowResponse => ({
    id: 'w1',
    name: state.name,
    visibility: 'private',
    owned: options.owned ?? true,
    available: true,
    allowFork: false,
    generateInsight: false,
    forkCount: 0,
    startInput: 'text',
    steps: state.steps.map(stepView),
  });

  /** The graph the server would answer: a `previous` edge per pair and a `reference` edge per `{step:N}` read. */
  const graphView = (): WorkflowGraphResponse => ({
    workflowId: 'w1',
    nodes: state.steps.map((seed, index) => ({
      id: seed.id,
      stepOrder: index + 1,
      ...(seed.name === undefined ? {} : { name: seed.name }),
      type: seed.type ?? 'echo',
      mode: seed.mode ?? 'inline',
      readsRunInput: index === 0,
    })),
    edges: state.steps.flatMap((seed, index): Edge[] => {
      const edges: Edge[] = [];
      const previous = state.steps[index - 1];
      if (previous) edges.push({ fromStepId: previous.id, toStepId: seed.id, kind: 'previous' });
      const head = /^\{step:([^.[\]{}]+)}$/.exec(seed.inputRef ?? '')?.[1];
      const from = head
        ? /^\d+$/.test(head)
          ? state.steps[Number(head) - 1]
          : state.steps.find((other) => other.name === head)
        : undefined;
      if (from && state.steps.indexOf(from) < index) {
        edges.push({ fromStepId: from.id, toStepId: seed.id, kind: 'reference' });
      }
      return edges;
    }),
    problems: state.problems,
  });

  const respond = (call: RecordedCall): FakeReply => {
    const { method, path, body } = call;
    const fields = (body ?? {}) as Record<string, unknown>;
    if (method === 'GET' && path === `${WORKFLOW_PATH}/graph`) {
      return { status: 200, body: graphView() };
    }
    if (method === 'GET' && path === '/api/v1/capabilities') {
      return {
        status: 200,
        body: {
          mediaEnabled: options.media ?? true,
          productVideoEnabled: options.productVideo ?? true,
        },
      };
    }
    if (method === 'POST' && path === '/api/v1/workflows') {
      return { status: 201, body: { ...view(), id: 'new1', name: fields['name'], steps: [] } };
    }
    if (path === WORKFLOW_PATH) {
      if (method === 'GET') return { status: 200, body: view() };
      if (method === 'PATCH') {
        state.name = String(fields['name'] ?? state.name);
        return { status: 200, body: view() };
      }
      if (method === 'DELETE') return { status: 204 };
    }
    if (method === 'POST' && path === `${WORKFLOW_PATH}/steps`) {
      created += 1;
      const seed: StepSeed = { id: `n${created}`, type: String(fields['type']) };
      if (typeof fields['name'] === 'string') seed.name = fields['name'];
      state.steps.push(seed);
      return { status: 201, body: stepView(seed, state.steps.length - 1) };
    }
    if (method === 'PUT' && path === `${WORKFLOW_PATH}/steps/order`) {
      const ids = fields['stepIds'] as string[];
      state.steps = ids.flatMap((id) => state.steps.find((step) => step.id === id) ?? []);
      return { status: 204 };
    }
    const stepId = STEP_PATH.exec(path)?.[1];
    const index = state.steps.findIndex((step) => step.id === stepId);
    if (stepId && index >= 0) {
      const seed = state.steps[index] as StepSeed;
      if (method === 'DELETE') {
        state.steps.splice(index, 1);
        return { status: 204 };
      }
      if (method === 'PATCH') {
        if ('name' in fields) seed.name = String(fields['name']);
        if ('inputRef' in fields) seed.inputRef = String(fields['inputRef']) || null;
        if ('config' in fields) seed.config = fields['config'] as Record<string, unknown>;
        return { status: 200, body: stepView(seed, index) };
      }
    }
    return { status: 404, body: { status: 404, detail: 'Not found' } };
  };

  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string, init?: RequestInit) => {
      const call: RecordedCall = {
        method: init?.method ?? 'GET',
        path: input.split('?')[0] ?? input,
        body: typeof init?.body === 'string' ? JSON.parse(init.body) : undefined,
      };
      calls.push(call);
      const reply = (await options.override?.(call)) ?? respond(call);
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), {
        status: reply.status,
      });
    }),
  );
  return { calls, state };
}

export const writes = (calls: RecordedCall[]) => calls.filter((call) => call.method !== 'GET');

export const problem = (status: number, body: Record<string, unknown> = {}): FakeReply => ({
  status,
  body: { status, ...body },
});
