import type { ChatMessageFeedback } from '@flow-cortex/api-client';
import { strippedLength } from '@flow-cortex/ui-kit';
import { ThumbsDown } from '@phosphor-icons/react/dist/csr/ThumbsDown';
import { ThumbsUp } from '@phosphor-icons/react/dist/csr/ThumbsUp';
import { useId, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { chatProblem } from './chatProblem';
import { useRateMessage } from './useConversations';

/** Matches the backend, which counts code points of the stripped reason. */
export const MAX_REASON_LENGTH = 500;

type Verdict = ChatMessageFeedback['verdict'];

const VERDICTS: readonly Verdict[] = ['up', 'down'];
const ICONS = { up: ThumbsUp, down: ThumbsDown };

interface AnswerRatingProps {
  conversationId: string;
  messageId: string;
  feedback: ChatMessageFeedback | null;
}

/** Thumbs up or down on an answer. The thumb is saved at once, a reason is optional; pressing it again removes both. */
export function AnswerRating({ conversationId, messageId, feedback }: Readonly<AnswerRatingProps>) {
  const { t } = useTranslation();
  const reasonId = useId();
  const counterId = useId();
  const rate = useRateMessage(conversationId, messageId);
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState(feedback?.reason ?? '');
  const problem = rate.isError ? chatProblem(rate.error, t) : null;
  const length = strippedLength(reason);
  const over = length > MAX_REASON_LENGTH;

  const pick = (verdict: Verdict) => {
    if (rate.isPending) return;
    if (feedback?.verdict === verdict) {
      rate.mutate(null, {
        onSuccess: () => {
          setOpen(false);
          setReason('');
        },
      });
    } else {
      rate.mutate(
        { verdict },
        {
          onSuccess: () => {
            setReason('');
            setOpen(true);
          },
        },
      );
    }
  };

  const saveReason = (event: FormEvent) => {
    event.preventDefault();
    if (!feedback || over || rate.isPending) return;
    rate.mutate(
      { verdict: feedback.verdict, reason: reason.trim() },
      { onSuccess: () => setOpen(false) },
    );
  };

  return (
    <div className="chat-rating">
      <div className="chat-rating__row" role="group" aria-label={t('chat.rating.label')}>
        {VERDICTS.map((verdict) => {
          const Icon = ICONS[verdict];
          const pressed = feedback?.verdict === verdict;
          return (
            <button
              key={verdict}
              type="button"
              className="chat-button chat-button--quiet chat-rating__thumb"
              aria-label={t(`chat.rating.${verdict}`)}
              aria-pressed={pressed}
              aria-busy={rate.isPending}
              onClick={() => pick(verdict)}
            >
              <Icon size={16} weight={pressed ? 'fill' : 'regular'} aria-hidden="true" />
            </button>
          );
        })}
        {feedback && !open && (
          <button type="button" className="chat-button chat-button--quiet" onClick={() => setOpen(true)}>
            {t(feedback.reason ? 'chat.rating.editReason' : 'chat.rating.addReason')}
          </button>
        )}
      </div>
      {feedback && open && (
        <form className="chat-edit" onSubmit={saveReason}>
          <label className="chat-message__notice" htmlFor={reasonId}>
            {t(`chat.rating.reason.${feedback.verdict}`)}
          </label>
          <textarea
            id={reasonId}
            className="chat-edit__input"
            rows={2}
            value={reason}
            aria-describedby={counterId}
            aria-invalid={over || undefined}
            onChange={(event) => setReason(event.target.value)}
          />
          <div className="chat-edit__row">
            <span id={counterId} className={over ? 'chat-counter chat-counter--over' : 'chat-counter'}>
              {over
                ? t('chat.rating.over', { max: MAX_REASON_LENGTH })
                : t('chat.composer.counter', { length, max: MAX_REASON_LENGTH })}
            </span>
            <button type="button" className="chat-button" onClick={() => setOpen(false)}>
              {t('chat.rating.skip')}
            </button>
            <button type="submit" className="chat-button chat-button--primary" disabled={over || rate.isPending}>
              {rate.isPending ? t('chat.rating.saving') : t('chat.rating.save')}
            </button>
          </div>
        </form>
      )}
      {problem && (
        <p role="alert" className="form-error">
          {problem.message}
        </p>
      )}
    </div>
  );
}
