import type { AdminChatLog, AdminChatLogMessage } from '@flow-cortex/api-client';
import { useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { Timestamp } from '../../app/AdminList';
import { StatusPill } from '../../app/StatusPill';

function Message({ message }: Readonly<{ message: AdminChatLogMessage }>) {
  const { t } = useTranslation();
  const { feedback } = message;
  return (
    <li className={message.superseded ? 'chat-log-message is-superseded' : 'chat-log-message'}>
      <div className="chat-log-message__meta">
        <strong>
          {t(message.role === 'user' ? 'chat.log.thread.member' : 'chat.log.thread.assistant')}
        </strong>
        <Timestamp value={message.createdAt} />
        {message.superseded && (
          <StatusPill tone="warning" label={t('chat.log.thread.superseded')} />
        )}
        {message.kind !== 'text' && (
          <StatusPill
            tone="info"
            label={t(`chat.log.thread.kind.${message.kind}`, { defaultValue: message.kind })}
          />
        )}
        {message.status !== 'done' && (
          <StatusPill
            tone={message.status === 'failed' ? 'error' : 'muted'}
            label={t(`chat.log.thread.status.${message.status}`, { defaultValue: message.status })}
          />
        )}
        {feedback && (
          <StatusPill
            tone={feedback.verdict === 'up' ? 'success' : 'error'}
            label={t(
              feedback.verdict === 'up' ? 'chat.log.thread.ratedUp' : 'chat.log.thread.ratedDown',
            )}
          />
        )}
      </div>
      <p className="chat-log-message__body">{message.body || t('chat.log.thread.noText')}</p>
      {feedback?.reason && (
        <p className="chat-log-message__note">
          {t('chat.log.thread.ratingReason', { reason: feedback.reason })}
        </p>
      )}
      {message.payload != null && (
        <details>
          <summary>{t('chat.log.thread.data')}</summary>
          <pre className="chat-log-message__data">{JSON.stringify(message.payload, null, 2)}</pre>
        </details>
      )}
    </li>
  );
}

/** One conversation as it was released: plain text only, so nothing a member wrote is rendered as markup. */
export function ChatLogThread({
  log,
  onBack,
}: Readonly<{ log: AdminChatLog; onBack: () => void }>) {
  const { t } = useTranslation();
  const headingRef = useRef<HTMLHeadingElement>(null);
  useEffect(() => headingRef.current?.focus(), []);
  return (
    <section className="cortex-admin-panel">
      <button type="button" className="cortex-admin-btn" onClick={onBack}>
        {t('chat.log.thread.back')}
      </button>
      <h2 ref={headingRef} tabIndex={-1}>
        {log.title}
      </h2>
      <p className="chat-log-message__note">
        {t('chat.log.thread.meta', {
          member: log.conversation.memberEmail ?? log.conversation.memberId,
          id: log.conversation.id,
        })}
      </p>
      {log.messages.length === 0 ? (
        <p>{t('chat.log.thread.empty')}</p>
      ) : (
        <ol className="chat-log-thread" aria-label={t('chat.log.thread.list')}>
          {log.messages.map((message) => (
            <Message key={message.id} message={message} />
          ))}
        </ol>
      )}
    </section>
  );
}
