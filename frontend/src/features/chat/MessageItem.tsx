import type { ChatMessage } from '@flow-cortex/api-client';
import { Paperclip } from '@phosphor-icons/react/dist/csr/Paperclip';
import { PencilSimple } from '@phosphor-icons/react/dist/csr/PencilSimple';
import { Markdown, NodiAvatar, type NodiAvatarMood } from '@flow-cortex/ui-kit';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';
import { AnswerRating } from './AnswerRating';
import { readCard, readRunId } from './cards/cardModel';
import { ConfirmCard } from './cards/ConfirmCard';
import type { ListedStatus } from './cards/finishedRuns';
import { RunCard } from './cards/RunCard';
import { ScriptCard } from './cards/ScriptCard';
import {
  isScriptFailure,
  isScriptPayload,
  isWritingScript,
  readScriptCard,
} from './cards/scriptModel';
import { Skeleton } from '../../app/Skeleton';
import { chatProblem } from './chatProblem';
import { EditMessageForm } from './EditMessageForm';
import { useRetryMessage } from './useConversations';

const attachmentPayload = z.object({
  attachments: z
    .array(
      z.object({
        uploadId: z.string().min(1),
        fileName: z.string().trim().min(1),
      }),
    )
    .max(10),
});

function Speaker({ role }: Readonly<{ role: 'user' | 'assistant' }>) {
  const { t } = useTranslation();
  return (
    <span className="chat-message__speaker">
      {role === 'user' ? t('chat.thread.you') : t('chat.thread.assistant')}
    </span>
  );
}

function FailedNotice({
  conversationId,
  messageId,
  canRetry,
  text,
}: Readonly<{
  conversationId: string;
  messageId?: string | undefined;
  canRetry: boolean;
  text: string;
}>) {
  const { t } = useTranslation();
  const retry = useRetryMessage(conversationId, messageId ?? '');
  const problem = retry.isError ? chatProblem(retry.error, t) : null;
  return (
    <div className="chat-message__failed">
      <p className="chat-message__notice">{text}</p>
      {messageId !== undefined && canRetry && (
        <button
          type="button"
          className="chat-button"
          disabled={retry.isPending}
          onClick={() => retry.mutate()}
        >
          {t('chat.thread.tryAgain')}
        </button>
      )}
      {problem && (
        <p role="alert" className="form-error">
          {problem.message}
        </p>
      )}
    </div>
  );
}

function notice(status: string | undefined, t: ReturnType<typeof useTranslation>['t']) {
  if (status === 'stopped') return t('chat.thread.stopped');
  if (status === 'streaming') return t('chat.thread.streaming');
  return null;
}

interface UserMessageProps {
  conversationId: string;
  message: ChatMessage;
  canEdit: boolean;
  onEdited: () => void;
}

function UserMessage({ conversationId, message, canEdit, onEdited }: Readonly<UserMessageProps>) {
  const { t } = useTranslation();
  const [editing, setEditing] = useState(false);
  const editButton = useRef<HTMLButtonElement>(null);
  const wasEditing = useRef(false);
  useEffect(() => {
    if (wasEditing.current && !editing) editButton.current?.focus();
    wasEditing.current = editing;
  }, [editing]);
  const payload = attachmentPayload.safeParse(message.payload);
  const attachments = payload.success ? payload.data.attachments : [];
  return (
    <li className="chat-message chat-message--user">
      <Speaker role="user" />
      {attachments.length > 0 && (
        <ul className="chat-message__attachments" aria-label={t('chat.composer.attach')}>
          {attachments.map(({ uploadId, fileName }) => (
            <li key={uploadId}>
              <Paperclip size={14} aria-hidden="true" />
              {fileName}
            </li>
          ))}
        </ul>
      )}
      {editing && message.id !== undefined ? (
        <EditMessageForm
          conversationId={conversationId}
          messageId={message.id}
          text={message.body ?? ''}
          attachments={attachments}
          blocked={!canEdit}
          onCancel={() => setEditing(false)}
          onEdited={() => {
            setEditing(false);
            onEdited();
          }}
        />
      ) : (
        <>
          <p className="chat-message__text">{message.body}</p>
          {canEdit && message.id !== undefined && (
            <button
              ref={editButton}
              type="button"
              className="chat-button chat-button--quiet chat-message__edit"
              aria-label={t('chat.edit.open')}
              onClick={() => setEditing(true)}
            >
              <PencilSimple size={14} aria-hidden="true" />
              {t('chat.edit.short')}
            </button>
          )}
        </>
      )}
    </li>
  );
}

interface MessageItemProps {
  conversationId: string;
  message: ChatMessage;
  /** Whether a sent message can be edited now: chat is on and no answer is running. */
  canEdit: boolean;
  /** An edit was taken and the thread read back, so this message is gone from it. */
  onEdited: () => void;
  /** What the run history says of a run in the thread. */
  listedStatus: (runId: string) => ListedStatus;
  /** The text of this answer as streamed so far, while it is still being written. */
  liveText?: string | undefined;
  /** Whether this is the last message of the thread: only then can a failed answer be retried. */
  isLast: boolean;
  /** An answer is being written in this thread. */
  answering?: boolean;
  /** That answer is a new video script. */
  writingScript?: boolean;
}

export function MessageItem({
  conversationId,
  message,
  canEdit,
  onEdited,
  listedStatus,
  liveText,
  isLast,
  answering = false,
  writingScript = false,
}: Readonly<MessageItemProps>) {
  const { t } = useTranslation();
  if (message.role === 'user') {
    return (
      <UserMessage
        conversationId={conversationId}
        message={message}
        canEdit={canEdit}
        onEdited={onEdited}
      />
    );
  }
  if (message.kind === 'card' && message.id !== undefined && isScriptPayload(message.payload)) {
    const script = readScriptCard(message.payload);
    if (script === null) return null;
    return (
      <li className="chat-message chat-message--assistant chat-message--script">
        <div className="chat-message__gutter" aria-hidden="true">
          <NodiAvatar size={36} mood="idle" decorative />
        </div>
        <div className="chat-message__content">
          <Speaker role="assistant" />
          <ScriptCard
            conversationId={conversationId}
            messageId={message.id}
            card={script}
            answering={answering}
            writingScript={writingScript}
          />
        </div>
      </li>
    );
  }
  if (message.kind === 'card' && message.id !== undefined) {
    const card = readCard(message.payload);
    if (card === null) return null;
    return (
      <li className="chat-message chat-message--assistant">
        <div className="chat-message__gutter" aria-hidden="true">
          <NodiAvatar size={36} mood="idle" decorative />
        </div>
        <div className="chat-message__content">
          <Speaker role="assistant" />
          <ConfirmCard conversationId={conversationId} messageId={message.id} card={card} />
        </div>
      </li>
    );
  }
  if (message.kind === 'run') {
    const runId = readRunId(message.payload);
    if (runId === null) return null;
    return (
      <li className="chat-message chat-message--assistant">
        <div className="chat-message__gutter" aria-hidden="true">
          <NodiAvatar size={36} mood="idle" decorative />
        </div>
        <div className="chat-message__content">
          <Speaker role="assistant" />
          <RunCard runId={runId} listed={listedStatus(runId)} />
        </div>
      </li>
    );
  }
  const stored = message.body ?? '';
  const streamed = message.status === 'streaming' && (liveText?.length ?? 0) > stored.length;
  const body = streamed ? (liveText ?? '') : stored;
  const failed = message.status === 'failed';
  const writing = message.status === 'streaming' && isWritingScript(message.payload);
  const status = failed || writing ? null : notice(message.status, t);
  // A turn that only produced a card ends done with an empty body: nothing to bubble.
  if (body.trim() === '' && status === null && !failed && !writing) return null;
  const rateable =
    body.trim() !== '' && (message.status === 'done' || message.status === 'stopped');
  let mood: NodiAvatarMood = 'idle';
  if (failed) mood = 'error';
  else if (message.status === 'streaming') mood = 'thinking';
  return (
    <li className="chat-message chat-message--assistant">
      <div className="chat-message__gutter" aria-hidden="true">
        <NodiAvatar size={36} mood={mood} decorative />
      </div>
      <div className="chat-message__content">
        <Speaker role="assistant" />
        {body.trim() !== '' && <Markdown mode="answer">{body}</Markdown>}
        {failed && (
          <FailedNotice
            conversationId={conversationId}
            messageId={message.id}
            canRetry={isLast}
            text={t(isScriptFailure(message.payload) ? 'chat.script.failed' : 'chat.thread.failed')}
          />
        )}
        {status !== null && <p className="chat-message__notice">{status}</p>}
        {writing && (
          <>
            <p className="chat-message__notice">
              <strong>{t('chat.script.writing')}</strong>
            </p>
            <p className="chat-message__notice">{t('chat.script.writingHint')}</p>
            <Skeleton shape="row" count={2} />
          </>
        )}
        {rateable && message.id !== undefined && (
          <AnswerRating
            conversationId={conversationId}
            messageId={message.id}
            feedback={message.feedback ?? null}
          />
        )}
      </div>
    </li>
  );
}
