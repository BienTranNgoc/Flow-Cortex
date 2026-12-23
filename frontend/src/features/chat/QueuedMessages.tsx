import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { MAX_QUEUED } from './chatStorage';
import type { SendQueue } from './stream/useSendQueue';

interface QueuedMessagesProps {
  queue: SendQueue;
  /** An answer is running or the thread is not current, so the queue cannot be resumed yet. */
  blocked: boolean;
}

/** The messages waiting behind the running answer, each removable, with a way on when they are held back. */
export function QueuedMessages({ queue, blocked }: Readonly<QueuedMessagesProps>) {
  const { t } = useTranslation();
  const headingId = useId();
  if (queue.items.length === 0) return null;
  return (
    <section className="chat-queue" aria-labelledby={headingId}>
      <h3 id={headingId} className="chat-queue__heading">
        {t('chat.queue.heading', { count: queue.items.length, max: MAX_QUEUED })}
      </h3>
      {queue.held && (
        <div role="alert" className="chat-queue__held">
          <p>{queue.problem ? queue.problem.message : t('chat.queue.heldFailed')}</p>
          {queue.problem?.resume && <p>{queue.problem.resume}</p>}
        </div>
      )}
      <ol className="chat-queue__list">
        {queue.items.map((item) => (
          <li key={item.key} className="chat-queue__item">
            <span className="chat-queue__text">{item.text}</span>
            {item.attachments.length > 0 && (
              <span className="chat-queue__meta">
                {t('chat.queue.images', { count: item.attachments.length })}
              </span>
            )}
            {queue.sendingKey === item.key ? (
              <output className="chat-queue__meta">{t('chat.composer.sending')}</output>
            ) : (
              <button
                type="button"
                className="chat-button chat-button--quiet"
                aria-label={t('chat.queue.removeLabel', { text: item.text })}
                onClick={() => queue.remove(item.key)}
              >
                {t('chat.queue.remove')}
              </button>
            )}
          </li>
        ))}
      </ol>
      {queue.held && (
        <button type="button" className="chat-button" disabled={blocked} onClick={queue.resume}>
          {t('chat.queue.resume')}
        </button>
      )}
    </section>
  );
}
