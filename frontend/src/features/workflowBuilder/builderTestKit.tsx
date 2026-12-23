import type {
  Edge,
  ParamField,
  Problem,
  StepFiles,
  StepType,
  WorkflowGraphResponse,
  WorkflowReadinessResponse,
  WorkflowResponse,
  WorkflowStepResponse,
} from '@flow-cortex/api-client';
import { portsSnapshot, snapshot } from './stepParamSnapshot';
import type { FakeReply, RecordedCall } from '../../test/fakeApi';

interface SnapshotType {
  declared: boolean;
  closed: boolean;
  fields: unknown;
  pinRequired: boolean;
}

/** Every step type of `contracts/step-param-schemas.json`, in the wire shape of `GET /api/v1/step-types`. */
export function snapshotStepTypes(): StepType[] {
  return Object.entries(snapshot.types as Record<string, SnapshotType>).map(([type, entry]) => ({
    type,
    schema: {
      declared: entry.declared,
      closed: entry.closed,
      fields: structuredClone(entry.fields) as ParamField[],
    },
    pin: { models: [], tiers: [], required: entry.pinRequired },
    prices: null as unknown as StepType['prices'],
    files: structuredClone(portsSnapshot.types[type]) as StepFiles,
  }));
}

/** The models `llm.text` offers in the pin tests: one per tier. */
export const LLM_MODELS = [
  { modelKey: 'gemini-lite', providerKey: 'gemini', vendorLabel: 'Google', makerLabel: null, tier: 'cheap' },
  { modelKey: 'gemini-flash', providerKey: 'gemini', vendorLabel: 'Google', makerLabel: null, tier: 'standard' },
  { modelKey: 'gemini-pro', providerKey: 'gemini', vendorLabel: 'Google', makerLabel: null, tier: 'premium' },
] as const;

/** The models `image.gen` offers in the pin tests. */
export const IMAGE_MODELS = [
  { modelKey: 'imagen-4', providerKey: 'fal', vendorLabel: 'Google', makerLabel: null, tier: null },
  { modelKey: 'ideogram-v3-turbo', providerKey: 'ideogram', vendorLabel: null, makerLabel: 'Ideogram', tier: null },
] as const;

/**
 * The snapshot types with the pin options the catalog publishes for `llm.text` (models and three tiers)
 * and `image.gen` (models only, required) and a price table on every type, as a server with credits on answers.
 */
export function pinnableStepTypes(): StepType[] {
  return snapshotStepTypes().map((entry) => {
    const prices = { estimatorKind: 'rate_card', creditsPerRun: 1, rows: [] };
    if (entry.type === 'llm.text') {
      return {
        ...entry,
        pin: {
          models: structuredClone([...LLM_MODELS]),
          tiers: ['cheap', 'standard', 'premium'],
          required: false,
        },
        prices,
      };
    }
    if (entry.type === 'image.gen') {
      return {
        ...entry,
        pin: { models: structuredClone([...IMAGE_MODELS]), tiers: [], required: true },
        prices,
      };
    }
    return { ...entry, prices };
  });
}

/** What the step-types read answers: the types, a failure, or no answer at all. */
export type StepTypesAnswer = StepType[] | 'error' | 'pending';

/** A readiness answer as a test states it; without `warnings` the stub answers none. */
type ReadinessSeed = Omit<WorkflowReadinessResponse, 'warnings'> &
  Partial<Pick<WorkflowReadinessResponse, 'warnings'>>;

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
  adVideo?: boolean;
  steps?: StepSeed[];
  /** What the graph read reports as broken; a test clears it to model a fixed reference. */
  problems?: Problem[];
  /** What the readiness read reports; defaults to ready with every type available. */
  readiness?: ReadinessSeed;
  /** The keys the workflow's data store holds; none by default. */
  dataKeys?: string[];
  /** The fields of the workflow's input form; none by default. */
  inputFields?: WorkflowResponse['inputFields'];
  /** What the step-types read answers; defaults to the 39 types of the contract snapshot. */
  stepTypes?: StepTypesAnswer;
  /** The workflow's status and cost line, for the publish tests. */
  status?: 'draft' | 'published';
  estimatedCredits?: number;
  /**
   * What the estimate read answers, from the steps as they are when it is read: the credits of each step in
   * order (`null` for one the server cannot price), or `'off'` for credits switched off (503). Without it the
   * estimate follows `estimatedCredits`, and answers 503 when that is absent too.
   */
  estimate?: (steps: StepSeed[]) => (number | null)[] | 'off';
  visibility?: 'private' | 'unlisted' | 'public';
  publishedVersionId?: string;
  /** The version number the pointer names, as the diff's published side reports it; the owner's `servedVersion` is always null. */
  pointerVersion?: number;
  /** How many changes the draft holds beyond the pointed version; the diff lists that many moved steps. */
  draftChanges?: number;
  /** What a save of a version answers: its number and id, and whether the draft matched the latest version. */
  savedVersion?: { version: number; id?: string; deduplicated?: boolean };
  /** Answers a call instead of the stateful default; return undefined to fall through. */
  override?: (call: RecordedCall) => FakeReply | undefined | Promise<FakeReply | undefined>;
}

export interface BuilderApi {
  calls: RecordedCall[];
  state: {
    name: string;
    status: 'draft' | 'published';
    steps: StepSeed[];
    problems: Problem[];
    readiness: ReadinessSeed;
    /** What the step-types read answers now; a test may change it before a Retry. */
    stepTypes: StepTypesAnswer;
    /** The version id members run, as the pointer move last set it. */
    pointerId: string | undefined;
  };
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
    status: options.status ?? 'draft',
    pointerId: options.publishedVersionId,
    pointerVersion: options.pointerVersion ?? 1,
    draftChanges: options.draftChanges ?? 0,
    readiness: structuredClone(
      options.readiness ?? { ready: true, faults: [], unavailableTypes: [] },
    ),
    stepTypes: options.stepTypes ?? snapshotStepTypes(),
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
    visibility: options.visibility ?? 'private',
    ...(state.pointerId ? { publishedVersionId: state.pointerId } : {}),
    servedVersion: null,
    owned: options.owned ?? true,
    bookmarked: false,
    available: true,
    allowFork: false,
    generateInsight: false,
    forkCount: 0,
    startInput: 'text',
    inputFields: options.inputFields ?? [],
    steps: state.steps.map((seed, index) => stepView(seed, index)),
    status: state.status,
    ...(options.estimatedCredits === undefined
      ? {}
      : { estimatedCredits: options.estimatedCredits }),
  });

  /** The step a `{step:HEAD}` reference names: an order, or a name. */
  const referenced = (head: string) =>
    /^\d+$/.test(head)
      ? state.steps[Number(head) - 1]
      : state.steps.find((other) => other.name === head);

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
      const from = head ? referenced(head) : undefined;
      if (from && state.steps.indexOf(from) < index) {
        edges.push({ fromStepId: from.id, toStepId: seed.id, kind: 'reference' });
      }
      return edges;
    }),
    problems: state.problems,
  });

  /** The estimate the server would answer for the steps as they are now. */
  const estimateReply = (): FakeReply => {
    const fallback = options.estimatedCredits;
    const lines =
      options.estimate?.(state.steps) ??
      (fallback === undefined
        ? 'off'
        : state.steps.map((_, index) => (index === 0 ? fallback : 0)));
    if (lines === 'off') return { status: 503, body: { status: 503, code: 'feature.turnedOff' } };
    return {
      status: 200,
      body: {
        totalCredits: lines.reduce<number>((sum, credits) => sum + (credits ?? 0), 0),
        complete: lines.every((credits) => credits !== null),
        steps: state.steps.map((seed, index) => ({
          stepId: seed.id,
          stepOrder: index + 1,
          type: seed.type ?? 'echo',
          credits: lines[index] ?? null,
        })),
      },
    };
  };

  const readReply = ({ method, path }: RecordedCall): FakeReply | undefined => {
    if (method !== 'GET') return undefined;
    if (path === `${WORKFLOW_PATH}/graph`) return { status: 200, body: graphView() };
    if (path === `${WORKFLOW_PATH}/diff`) {
      if (!state.pointerId) return { status: 404, body: { status: 404 } };
      return {
        status: 200,
        body: {
          source: { ref: 'published', version: state.pointerVersion },
          target: { ref: 'draft', version: null },
          skeleton: false,
          name: { changed: false },
          steps: Array.from({ length: state.draftChanges }, (_, index) => ({
            id: `moved${index}`,
            change: 'moved',
          })),
        },
      };
    }
    if (path === `${WORKFLOW_PATH}/readiness`) {
      return { status: 200, body: { warnings: [], ...state.readiness } };
    }
    if (path === `${WORKFLOW_PATH}/data`) {
      const entries = (options.dataKeys ?? []).map((key) => ({ key, readableByRunners: false }));
      return { status: 200, body: { entries, maxKeys: 100, maxValueBytes: 524288 } };
    }
    if (path === `${WORKFLOW_PATH}/estimate`) return estimateReply();
    if (path === '/api/v1/step-types') {
      return state.stepTypes === 'error'
        ? { status: 500, body: { status: 500 } }
        : { status: 200, body: state.stepTypes };
    }
    if (path === '/api/v1/capabilities') {
      return {
        status: 200,
        body: {
          mediaEnabled: options.media ?? true,
          adVideoEnabled: options.adVideo ?? true,
        },
      };
    }
    return undefined;
  };

  const workflowReply = (
    { method, path }: RecordedCall,
    fields: Record<string, unknown>,
  ): FakeReply | undefined => {
    if (method === 'POST' && path === '/api/v1/workflows') {
      return { status: 201, body: { ...view(), id: 'new1', name: fields['name'], steps: [] } };
    }
    if (path !== WORKFLOW_PATH) return undefined;
    if (method === 'GET') return { status: 200, body: view() };
    if (method === 'PATCH') {
      if (typeof fields['name'] === 'string') state.name = fields['name'];
      if (fields['status'] === 'draft' || fields['status'] === 'published') {
        state.status = fields['status'];
      }
      return { status: 200, body: view() };
    }
    if (method === 'DELETE') return { status: 204 };
    return undefined;
  };

  const addReply = (fields: Record<string, unknown>): FakeReply => {
    created += 1;
    const seed: StepSeed = { id: `n${created}`, type: String(fields['type']) };
    if (typeof fields['name'] === 'string') seed.name = fields['name'];
    if (typeof fields['inputRef'] === 'string') seed.inputRef = fields['inputRef'];
    if (fields['config'] && typeof fields['config'] === 'object') {
      seed.config = fields['config'] as Record<string, unknown>;
    }
    // Like the server: a position takes that order and the later steps move up; none appends.
    const at = typeof fields['position'] === 'number' ? fields['position'] - 1 : state.steps.length;
    state.steps.splice(at, 0, seed);
    return { status: 201, body: stepView(seed, at) };
  };

  const stepsReply = (
    { method, path }: RecordedCall,
    fields: Record<string, unknown>,
  ): FakeReply | undefined => {
    if (method === 'POST' && path === `${WORKFLOW_PATH}/steps`) return addReply(fields);
    if (method === 'PUT' && path === `${WORKFLOW_PATH}/steps/order`) {
      const ids = fields['stepIds'] as string[];
      state.steps = ids.flatMap((id) => state.steps.find((step) => step.id === id) ?? []);
      return { status: 204 };
    }
    return undefined;
  };

  const oneStepReply = (
    { method, path }: RecordedCall,
    fields: Record<string, unknown>,
  ): FakeReply | undefined => {
    const stepId = STEP_PATH.exec(path)?.[1];
    const index = state.steps.findIndex((step) => step.id === stepId);
    if (!stepId || index < 0) return undefined;
    const seed = state.steps[index] as StepSeed;
    if (method === 'DELETE') {
      state.steps.splice(index, 1);
      return { status: 204 };
    }
    if (method !== 'PATCH') return undefined;
    if ('name' in fields) seed.name = String(fields['name']);
    if ('inputRef' in fields) seed.inputRef = String(fields['inputRef']) || null;
    if ('config' in fields) seed.config = fields['config'] as Record<string, unknown>;
    return { status: 200, body: stepView(seed, index) };
  };

  /** The version a save answered, so the pointer move can name its number. */
  const saved = {
    id: options.savedVersion?.id ?? `v${options.savedVersion?.version ?? 2}`,
    version: options.savedVersion?.version ?? 2,
  };
  const versionsReply = (
    { method, path }: RecordedCall,
    fields: Record<string, unknown>,
  ): FakeReply | undefined => {
    if (method === 'POST' && path === `${WORKFLOW_PATH}/versions`) {
      const deduplicated = options.savedVersion?.deduplicated ?? false;
      return {
        status: deduplicated ? 200 : 201,
        body: {
          version: {
            ...saved,
            source: 'manual',
            publishedAt: '2026-12-04T00:00:00Z',
            published: false,
          },
          deduplicated,
        },
      };
    }
    if (method === 'PATCH' && path === `${WORKFLOW_PATH}/published-version`) {
      state.pointerId = String(fields['versionId']);
      if (state.pointerId === saved.id) state.pointerVersion = saved.version;
      state.draftChanges = 0;
      return { status: 200, body: view() };
    }
    return undefined;
  };

  const respond = (call: RecordedCall): FakeReply => {
    const fields = (call.body ?? {}) as Record<string, unknown>;
    return (
      readReply(call) ??
      versionsReply(call, fields) ??
      workflowReply(call, fields) ??
      stepsReply(call, fields) ??
      oneStepReply(call, fields) ?? { status: 404, body: { status: 404, detail: 'Not found' } }
    );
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
      if (call.path === '/api/v1/step-types' && state.stepTypes === 'pending') {
        await new Promise<never>(() => undefined);
      }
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
