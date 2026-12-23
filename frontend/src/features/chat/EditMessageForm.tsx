import type { Attachment } from '@flow-cortex/api-client';
import { strippedLength } from '@flow-cortex/ui-kit';
import { useEffect, useId, useRef, useState, type FormEvent, type KeyboardEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { chatProblem } from './chatProblem';
import { isSubmitKey, nextSendKey, type SendKey } from './composerKeys';
import { MAX_MESSAGE_LENGTH } from './Composer';
import { useEditMessage } from './useConversations';

interface EditMessageFormProps {
  conversationId: string;
  messageId: string;
  text: string;
  /** Sent again with the new text: an edit changes the words, not the images. */
  attachments: Attachment[];
  /** An answer is running, so the server would refuse the edit. */
  blocked: boolean;
  onCancel: () => void;
  onEdited: () => void;
}

/** Rewrites a sent message in place; sending it replaces that message and everything after it. */
export function EditMessageForm({
  conversationId,
  messageId,
  text,
  attachments,
  blocked,
  onCancel,
  onEdited,
}: Readonly<EditMessageFormProps>) {
  const { t } = useTranslation();
  const inputId = useId();
  const hintId = useId();
  const inputRef = useRef<HTMLTextAreaElement>(null);
  const sendKey = useRef<SendKey | null>(null);
  const [draft, setDraft] = useState(text);
  const edit = useEditMessage(conversationId, messageId);
  const problem = edit.isError ? chatProblem(edit.error, t) : null;
  const words = draft.trim();
  const over = strippedLength(draft) > MAX_MESSAGE_LENGTH;
  const canSend = words !== '' && !over && !blocked && !edit.isPending;

  useEffect(() => {
    const input = inputRef.current;
    input?.focus();
    input?.setSelectionRange(input.value.length, input.value.length);
  }, []);

  const submit = (event: FormEvent | KeyboardEvent) => {
    event.preventDefault();
    if (!canSend) return;
    sendKey.current = nextSendKey(sendKey.current, words);
    edit.mutateAsync({ text: words, key: sendKey.current.key, attachments }).then(onEdited, () => {});
  };

  const onKeyDown = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    const { isComposing } = event.nativeEvent;
    if (event.key === 'Escape' && !isComposing && !edit.isPending) {
      event.preventDefault();
      onCancel();
    } else if (isSubmitKey({ key: event.key, shiftKey: event.shiftKey, isComposing })) {
      submit(event);
    }
  };

  return (
    <form className="chat-edit" onSubmit={submit}>
      <label className="chat-sr-only" htmlFor={inputId}>
        {t('chat.edit.label')}
      </label>
      <textarea
        id={inputId}
        ref={inputRef}
        className="chat-edit__input"
        rows={3}
        value={draft}
        aria-describedby={hintId}
        aria-invalid={over || undefined}
        onChange={(event) => setDraft(event.target.value)}
        onKeyDown={onKeyDown}
      />
      <p id={hintId} className={over ? 'chat-counter chat-counter--over' : 'chat-message__notice'}>
        {over ? t('chat.composer.over', { max: MAX_MESSAGE_LENGTH }) : t('chat.edit.hint')}
      </p>
      {problem && (
        <p role="alert" className="form-error">
          {problem.resume ? `${problem.message} ${problem.resume}` : problem.message}
        </p>
      )}
      <div className="chat-edit__row">
        <button type="button" className="chat-button" disabled={edit.isPending} onClick={onCancel}>
          {t('chat.edit.cancel')}
        </button>
        <button type="submit" className="chat-button chat-button--primary" disabled={!canSend}>
          {edit.isPending ? t('chat.composer.sending') : t('chat.edit.send')}
        </button>
      </div>
    </form>
  );
}
