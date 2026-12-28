import type { TFunction } from 'i18next';
import { useId, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../../lib/i18n';
import { CreditsRefusal } from '../../credits/CreditsRefusal';
import { formatCredits } from '../../credits/formatCredits';
import { useBalance } from '../../credits/useBalance';
import { stepTypeLabelKey } from '../../marketplace/stepTypeLabels';
import { chatProblem } from '../chatProblem';
import type { CardEstimate, CardEstimateStep } from './cardModel';
import { cardProblem, type CardProblem } from './cardProblem';
import type { ScriptRun } from './useScriptRun';

/** The kinds of work a script video is made of, by the type of their steps. */
const PRICE_LINES: Record<string, string> = {
  generate_speech: 'chat.script.price.voice',
  'image.gen': 'chat.script.price.pictures',
  still: 'chat.script.price.motion',
  concat_video: 'chat.script.price.joining',
};

function ScriptPrice({ price }: Readonly<{ price: CardEstimate }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const wallet = useBalance();
  const byType = new Map<string, CardEstimateStep[]>();
  for (const step of price.steps) {
    byType.set(step.type, [...(byType.get(step.type) ?? []), step]);
  }
  const left = wallet === undefined ? 0 : wallet.balance - price.totalCredits;
  return (
    <div className="chat-card__estimate">
      {byType.size > 0 && (
        <ul className="chat-card__estimate-steps" aria-label={t('chat.card.estimateSteps')}>
          {[...byType].map(([type, steps]) => {
            const key = PRICE_LINES[type] ?? stepTypeLabelKey(type);
            const name = key === null ? type : t(key);
            const unit = steps[0]?.credits ?? 0;
            const alike = steps.length > 1 && steps.every((step) => step.credits === unit);
            const sum = steps.reduce((total, step) => total + step.credits, 0);
            return (
              <li key={type} className="chat-card__estimate-step">
                <span>
                  {alike
                    ? t('chat.script.price.line', {
                        name,
                        n: steps.length,
                        price: formatCredits(unit, locale),
                      })
                    : name}
                </span>
                <span className="chat-card__credits">{formatCredits(sum, locale)}</span>
              </li>
            );
          })}
        </ul>
      )}
      <p className="chat-card__cost">
        <strong>
          {t('credits.estimatedCost', { amount: formatCredits(price.totalCredits, locale) })}
        </strong>
      </p>
      {wallet !== undefined && (
        <p className="chat-card__caption chat-card__credits">
          {t(left < 0 ? 'chat.script.price.short' : 'chat.script.price.balance', {
            balance: formatCredits(wallet.balance, locale),
            left: formatCredits(Math.abs(left), locale),
          })}
        </p>
      )}
    </div>
  );
}

function RunProblem({
  problem,
  run,
  onRun,
}: Readonly<{
  problem: CardProblem;
  run: ScriptRun;
  onRun: (acknowledgeCost: boolean) => void;
}>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  if (problem.kind === 'credits') {
    return (
      <>
        <CreditsRefusal
          message={problem.message}
          busy={run.starting}
          onRunAnyway={problem.canRunAnyway ? () => onRun(true) : undefined}
        />
        <p className="chat-card__caption">{t('chat.script.kept')}</p>
      </>
    );
  }
  let message: string;
  switch (problem.kind) {
    case 'repriced':
      message =
        problem.estimate === null || run.agreedCredits === null
          ? t('chat.card.repricedGeneric')
          : t('chat.script.repriced', {
              total: formatCredits(problem.estimate.totalCredits, locale),
              old: formatCredits(run.agreedCredits, locale),
            });
      break;
    case 'expired':
      message = t('chat.script.photoExpired');
      break;
    case 'card-expired':
      message = t('chat.card.expired');
      break;
    case 'invalid':
      message = Object.values(problem.fields)[0] ?? problem.message;
      break;
    default:
      message = problem.message;
  }
  return (
    <p role="alert" className="form-error">
      {message}
    </p>
  );
}

/** Why there is no price: what the script needs when the server says so. */
function priceRefusal(error: unknown, t: TFunction): string {
  const refused = cardProblem(error, t, activeLocale());
  const reason = refused.kind === 'invalid' ? Object.values(refused.fields)[0] : undefined;
  return reason ?? `${t('chat.script.priceFailed')} ${chatProblem(error, t).message}`;
}

interface ScriptRunPanelProps {
  run: ScriptRun;
  /** The price is not known yet, but it will be. */
  pricing: boolean;
  /** Something other than the price keeps the video from starting. */
  locked: boolean;
  /** An earlier press on Run did not finish: the next one gets the same video. */
  held: boolean;
  onRun: (acknowledgeCost: boolean) => void;
  onAskPrice: () => void;
  /** The other actions of the card. */
  children: ReactNode;
}

/** The foot of a script card: what the video costs, and the button that starts it. */
export function ScriptRunPanel({
  run,
  pricing,
  locked,
  held,
  onRun,
  onAskPrice,
  children,
}: Readonly<ScriptRunPanelProps>) {
  const { t } = useTranslation();
  const noteId = useId();
  const { price, priceError, problem, starting } = run;
  let label = t('chat.card.run');
  if (starting) label = t('chat.script.starting');
  else if (price !== null) {
    label = t('chat.script.run', { amount: formatCredits(price.totalCredits, activeLocale()) });
  }
  return (
    <>
      {price !== null && <ScriptPrice price={price} />}
      {pricing && <p className="chat-card__caption">{t('chat.script.pricing')}</p>}
      {priceError !== null && (
        <div className="chat-script__foot">
          <p role="alert" className="form-error">
            {priceRefusal(priceError, t)}
          </p>
          <button type="button" className="chat-button" disabled={locked} onClick={onAskPrice}>
            {t('chat.script.retry')}
          </button>
        </div>
      )}
      {held && <p className="chat-script__info">{t('chat.script.held')}</p>}
      {problem !== null && <RunProblem problem={problem} run={run} onRun={onRun} />}
      <div className="chat-script__foot">
        <button
          type="button"
          className="chat-button chat-button--primary"
          disabled={locked || price === null}
          // Stays focusable while the video starts, so a refusal leaves the focus here.
          aria-disabled={starting || undefined}
          aria-busy={starting}
          aria-describedby={noteId}
          onClick={() => onRun(false)}
        >
          {label}
        </button>
        {children}
      </div>
      <p id={noteId} className="chat-card__caption">
        {t('chat.script.chargedAfterRun')}
      </p>
    </>
  );
}
