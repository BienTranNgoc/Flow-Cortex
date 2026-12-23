import { useId, useRef, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { PairText } from './PairText';
import { saveProblem, saveProblemText } from './saveProblem';
import {
  useDecideMutation,
  useWordingSuggestionsQuery,
  type SuggestedPair,
  type WordingAction,
} from './useWording';
import './WordingCard.css';

interface PairRowProps {
  pair: SuggestedPair;
  decision: ReturnType<typeof useDecideMutation>;
  /** Resolves to whether the decision was stored. */
  onDecide: (pair: SuggestedPair, action: WordingAction) => Promise<boolean>;
}

function PairRow({ pair, decision, onDecide }: Readonly<PairRowProps>) {
  const { t } = useTranslation();
  const textId = useId();
  const textRef = useRef<HTMLParagraphElement>(null);
  const { zh, vi, current, declined, undo } = pair;
  const remembered = current === vi;
  const decided = remembered || declined;

  const sent = decision.variables;
  const last = sent?.pair.zh === zh && sent.pair.vi === vi ? sent.action : undefined;
  const failed = decision.isError && (last === 'undo') === decided ? last : undefined;
  const problem = failed && failed !== 'undo' ? saveProblem(decision.error) : undefined;

  let message = '';
  if (remembered) {
    message = undo?.kind === 'replaced' ? t('wording.said.replaced') : t('wording.said.remembered');
  } else if (declined) {
    message = t('wording.said.declined');
  } else if (last === 'undo' && decision.isSuccess) {
    message = t('wording.said.undone');
  }

  const button = (action: WordingAction, label: string) => (
    <button
      type="button"
      className={
        action === 'remember' || action === 'replace'
          ? 'cortex-btn cortex-btn--primary'
          : 'cortex-btn cortex-btn--secondary'
      }
      // Busy rather than disabled, so focus stays on the button while the decision is sent.
      aria-disabled={decision.isPending}
      aria-busy={decision.isPending && last === action}
      aria-describedby={textId}
      onClick={() => {
        void onDecide(pair, action).then((stored) => {
          // The pressed button leaves with the state it was offered under.
          if (stored) textRef.current?.focus();
        });
      }}
    >
      {decision.isPending && last === action
        ? t('wording.action.saving')
        : failed === action && problem?.kind === 'failed'
          ? t('wording.action.tryAgain')
          : label}
    </button>
  );

  let keep: ReactNode = null;
  let drop: ReactNode = null;
  if (decided) {
    drop = undo && button('undo', t('wording.action.undo'));
  } else if (current === null) {
    keep = button('remember', t('wording.action.remember'));
    drop = button('decline', t('wording.action.decline'));
  } else {
    keep = button('replace', t('wording.action.replace'));
    drop = button('decline', t('wording.action.keep'));
  }

  return (
    <li className="wording-card-pair">
      <p id={textId} ref={textRef} tabIndex={-1} className="wording-card-text">
        <PairText zh={zh} vi={vi} />
      </p>
      {!decided && current !== null && (
        <p>
          {t('wording.card.current')} <span lang="vi">{current}</span>
        </p>
      )}
      <p role="status">{message}</p>
      {failed && (
        <p role="alert">
          {problem ? saveProblemText(problem, t) : t('wording.problem.undoFailed')}
        </p>
      )}
      <div className="wording-actions">
        {keep}
        {drop}
        {(decided || problem?.kind === 'full') && (
          <Link className="action-link" to="/wording-memory">
            {t('wording.action.openMemory')}
          </Link>
        )}
      </div>
    </li>
  );
}

/**
 * Asks the owner of an approved dub which wording to keep for later videos. It only ever adds to
 * the run page: with nothing to say, or when the suggestions cannot be read, it is not there.
 */
export function WordingCard({ runId }: Readonly<{ runId: string }>) {
  const { t } = useTranslation();
  const { data } = useWordingSuggestionsQuery(runId);
  const decision = useDecideMutation(runId);
  // `isPending` lands a render later than a second press of a double click.
  const sending = useRef(false);

  if (!data || data.status === 'none') {
    return null;
  }

  const onDecide = async (pair: SuggestedPair, action: WordingAction) => {
    if (sending.current) return false;
    sending.current = true;
    try {
      await decision.mutateAsync({ pair, action });
      return true;
    } catch {
      // The mutation holds the error, which the row reads.
      return false;
    } finally {
      sending.current = false;
    }
  };

  const pairs = data.status === 'ready' ? data.pairs : [];
  let said = t('wording.card.title');
  if (data.status === 'looking') {
    said = t('wording.card.looking');
  } else if (data.status === 'failed') {
    said = t('wording.card.failed');
  } else if (pairs.length === 0) {
    said = t('wording.card.none');
  }

  return (
    <section className="wording-card" aria-label={t('wording.card.region')}>
      {/* One element through every state, so a screen reader hears the result arrive. */}
      <p role="status" className={pairs.length > 0 ? 'visually-hidden' : undefined}>
        {said}
      </p>
      {pairs.length > 0 && (
        <>
          <h2>{t('wording.card.title')}</h2>
          <ul className="wording-card-pairs">
            {pairs.map((pair) => (
              <PairRow
                key={`${pair.zh} ${pair.vi}`}
                pair={pair}
                decision={decision}
                onDecide={onDecide}
              />
            ))}
          </ul>
          <p className="wording-card-note">{t('wording.card.note')}</p>
        </>
      )}
      {data.status !== 'looking' && pairs.length === 0 && (
        <Link className="action-link" to="/wording-memory">
          {t('wording.action.addYourself')}
        </Link>
      )}
    </section>
  );
}
