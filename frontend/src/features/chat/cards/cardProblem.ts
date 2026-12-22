import { ApiError } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import i18n, { activeLocale, type Locale } from '../../../lib/i18n';
import { startProblem } from '../../workflow/startProblem';
import { chatProblemCode } from '../chatProblem';
import { readEstimate, type CardEstimate } from './cardModel';

/** What a card shows for a refused confirm. */
export type CardProblem =
  | { kind: 'credits'; message: string; canRunAnyway: boolean }
  /** An image of the card is gone. */
  | { kind: 'expired' }
  /** The card itself is past its expiry: the member asks again. */
  | { kind: 'card-expired' }
  /** The run costs something else now: `estimate` is the new price, read from the refusal. */
  | { kind: 'repriced'; estimate: CardEstimate | null }
  | { kind: 'invalid'; message: string; fields: Record<string, string> }
  | { kind: 'alert'; message: string };

export function cardProblem(
  error: unknown,
  t: TFunction = i18n.t,
  locale: Locale = activeLocale(),
): CardProblem {
  const code = chatProblemCode(error);
  if (code === 'chat-card-images-expired') return { kind: 'expired' };
  if (code === 'chat-card-expired') return { kind: 'card-expired' };
  if (code === 'chat-card-estimate-changed') {
    const raw = error instanceof ApiError ? (error.problem as { estimate?: unknown } | undefined)?.estimate : undefined;
    return { kind: 'repriced', estimate: readEstimate(raw) };
  }
  if (code === 'chat-card-invalid' && error instanceof ApiError) {
    return {
      kind: 'invalid',
      message: error.problem?.detail ?? t('chat.card.invalid'),
      fields: { ...error.problem?.errors },
    };
  }
  const problem = startProblem(error, t('chat.card.failed'), t, locale);
  if (problem.kind === 'credits') {
    return { kind: 'credits', message: problem.message, canRunAnyway: problem.canRunAnyway };
  }
  return {
    kind: 'alert',
    message: 'message' in problem ? problem.message : problem.summary,
  };
}
