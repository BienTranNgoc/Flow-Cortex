import type { ChatMessage } from '@flow-cortex/api-client';

export interface CardImage {
  uploadId: string;
  fileName: string;
}

export interface ProductFields {
  productName: string;
  description: string;
  cta: string;
  price: string;
  promotion: string;
}

export type CardState = 'pending' | 'images-expired' | 'started';

/** What one step of the workflow costs, as priced when the card was proposed. */
export interface CardEstimateStep {
  order: number;
  type: string;
  credits: number;
}

/** The price of a run: the total and each step, in step order. */
export interface CardEstimate {
  totalCredits: number;
  steps: CardEstimateStep[];
}

/** A confirm card as the server stored it. */
export interface CardModel {
  kind: 'run' | 'ad_video';
  state: CardState;
  workflowName: string;
  estimatedCredits: number | null;
  /** The priced breakdown; `null` for a card proposed while credits are off, or before cards were priced. */
  estimate: CardEstimate | null;
  /** When the card stops being confirmable (ISO time); `null` for a card from before cards expired. */
  expiresAt: string | null;
  uploads: CardImage[];
  input: string;
  /** The answers of the workflow's input form as the run will read them; absent on a card without a form. */
  answers?: CardAnswer[];
  product: ProductFields;
  runId: string | null;
}

export interface CardAnswer {
  label: string;
  value: string;
}

export const PRODUCT_FIELD_NAMES = ['productName', 'description', 'cta', 'price', 'promotion'] as const;

type Raw = Record<string, unknown>;

const isRecord = (value: unknown): value is Raw =>
  typeof value === 'object' && value !== null && !Array.isArray(value);

const text = (value: unknown): string => (typeof value === 'string' ? value : '');

function readUploads(value: unknown): CardImage[] {
  if (!Array.isArray(value)) return [];
  return value.flatMap((item) =>
    isRecord(item) && typeof item.uploadId === 'string'
      ? [{ uploadId: item.uploadId, fileName: text(item.fileName) }]
      : [],
  );
}

function readAnswers(value: unknown): CardAnswer[] {
  if (!Array.isArray(value)) return [];
  return value.flatMap((item) =>
    isRecord(item) && typeof item.label === 'string'
      ? [{ label: item.label, value: text(item.value) }]
      : [],
  );
}

const isCount = (value: unknown): value is number => typeof value === 'number' && Number.isFinite(value);

/** A priced breakdown from a card or from a refused confirm; `null` unless it has a numeric total. */
export function readEstimate(value: unknown): CardEstimate | null {
  if (!isRecord(value) || !isCount(value.totalCredits)) return null;
  const steps = Array.isArray(value.steps)
    ? value.steps.flatMap((step): CardEstimateStep[] =>
        isRecord(step) && isCount(step.credits) && typeof step.type === 'string'
          ? [{ order: isCount(step.order) ? step.order : 0, type: step.type, credits: step.credits }]
          : [],
      )
    : [];
  return { totalCredits: value.totalCredits, steps };
}

/** The card's expiry as a time, or `null` when it has none or it is not a time. */
export function expiryOf(card: Pick<CardModel, 'expiresAt'>): number | null {
  if (card.expiresAt === null) return null;
  const time = Date.parse(card.expiresAt);
  return Number.isNaN(time) ? null : time;
}

function readState(value: unknown): CardState {
  return value === 'started' || value === 'images-expired' ? value : 'pending';
}

/** The card a `card` message holds; `null` when its payload is not a card with a workflow name. */
export function readCard(payload: ChatMessage['payload']): CardModel | null {
  if (!isRecord(payload)) return null;
  const workflowName = text(payload.workflowName).trim();
  if (workflowName === '') return null;
  const product = isRecord(payload.adVideo) ? payload.adVideo : {};
  const credits = payload.estimatedCredits;
  return {
    kind: payload.type === 'ad_video' ? 'ad_video' : 'run',
    state: readState(payload.state),
    workflowName,
    estimatedCredits: isCount(credits) ? credits : null,
    estimate: readEstimate(payload.estimate),
    expiresAt: typeof payload.expiresAt === 'string' && payload.expiresAt !== '' ? payload.expiresAt : null,
    uploads: readUploads(payload.uploads),
    input: text(payload.input),
    answers: readAnswers(payload.answers),
    product: {
      productName: text(product.productName),
      description: text(product.description),
      cta: text(product.cta),
      price: text(product.price),
      promotion: text(product.promotion),
    },
    runId: typeof payload.runId === 'string' && payload.runId !== '' ? payload.runId : null,
  };
}

/** The run a `run` message points at, or a started card's own run. */
export function readRunId(payload: ChatMessage['payload']): string | null {
  const runId = isRecord(payload) ? payload.runId : undefined;
  return typeof runId === 'string' && runId !== '' ? runId : null;
}

/** Every run in a thread, in order, once each. */
export function threadRunIds(messages: readonly ChatMessage[]): string[] {
  const ids = messages.flatMap((message) => {
    const runId = message.kind === 'run' ? readRunId(message.payload) : null;
    return runId === null ? [] : [runId];
  });
  return [...new Set(ids)];
}
