import { useId, useRef } from 'react';
import { Link } from 'react-router-dom';
import { PairText } from './PairText';
import { saveProblem } from './saveProblem';
import {
  useDecideMutation,
  useWordingSuggestionsQuery,
  type SuggestedPair,
  type WordingAction,
} from './useWording';
import './WordingCard.css';

const TITLE = 'Remember for your next videos?';

interface PairRowProps {
  pair: SuggestedPair;
  decision: ReturnType<typeof useDecideMutation>;
  /** Resolves to whether the decision was stored. */
  onDecide: (pair: SuggestedPair, action: WordingAction) => Promise<boolean>;
}

function PairRow({ pair, decision, onDecide }: Readonly<PairRowProps>) {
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
    const verb = undo?.kind === 'replaced' ? 'Replaced' : 'Remembered';
    message = `${verb}. Used in videos you start from now on.`;
  } else if (declined) {
    message = "Okay, we won't suggest this again.";
  } else if (last === 'undo' && decision.isSuccess) {
    message = 'Undone. Nothing changed in your memory.';
  }

  const button = (action: WordingAction, label: string) => (
    <button
      type="button"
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
        ? 'Saving…'
        : failed === action && problem?.kind === 'failed'
          ? 'Try again'
          : label}
    </button>
  );

  return (
    <li className="wording-card-pair">
      <p id={textId} ref={textRef} tabIndex={-1} className="wording-card-text">
        <PairText zh={zh} vi={vi} />
      </p>
      {!decided && current !== null && (
        <p>
          Now remembered: <span lang="vi">{current}</span>
        </p>
      )}
      <p role="status">{message}</p>
      {failed && (
        <p role="alert">{problem ? problem.message : "Couldn't undo. Your choice still stands."}</p>
      )}
      <div className="wording-actions">
        {decided ? (
          undo && button('undo', 'Undo')
        ) : (
          <>
            {current === null ? button('remember', 'Remember') : button('replace', 'Replace')}
            {button('decline', current === null ? "Don't remember" : 'Keep current')}
          </>
        )}
        {(decided || problem?.kind === 'full') && (
          <Link className="action-link" to="/wording-memory">
            Open Wording memory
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
  let said = TITLE;
  if (data.status === 'looking') {
    said = 'Looking for wording to remember…';
  } else if (data.status === 'failed') {
    said = "Couldn't suggest wording this time. Your video is not affected.";
  } else if (pairs.length === 0) {
    said = 'No reusable wording found in your edits.';
  }

  return (
    <section className="wording-card" aria-label="Wording from your edits">
      {/* One element through every state, so a screen reader hears the result arrive. */}
      <p role="status" className={pairs.length > 0 ? 'visually-hidden' : undefined}>
        {said}
      </p>
      {pairs.length > 0 && (
        <>
          <h2>{TITLE}</h2>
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
          <p className="wording-card-note">Only this short phrase is saved. Only you can see it.</p>
        </>
      )}
      {data.status !== 'looking' && pairs.length === 0 && (
        <Link className="action-link" to="/wording-memory">
          Add it yourself
        </Link>
      )}
    </section>
  );
}
