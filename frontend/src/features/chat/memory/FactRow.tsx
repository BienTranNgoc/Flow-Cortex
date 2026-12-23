import type { ChatMemoryFact } from '@flow-cortex/api-client';
import { ClockCounterClockwise } from '@phosphor-icons/react/dist/csr/ClockCounterClockwise';
import { PencilSimple } from '@phosphor-icons/react/dist/csr/PencilSimple';
import { Trash } from '@phosphor-icons/react/dist/csr/Trash';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { Translate } from '../history/sessionTime';
import { FactForm } from './FactForm';
import { FactHistory } from './FactHistory';
import { formatFactTime } from './factTime';

interface FactRowProps {
  fact: ChatMemoryFact;
  now: Date;
  /** A deletion of any fact is under way, so no other can start. */
  deleteBusy: boolean;
  deleting: boolean;
  onDelete: () => void;
}

/** One remembered fact: rewrite it, look at what it said before, or delete it. */
export function FactRow({ fact, now, deleteBusy, deleting, onDelete }: Readonly<FactRowProps>) {
  const { t } = useTranslation();
  const historyId = useId();
  const editRef = useRef<HTMLButtonElement>(null);
  const wasEditing = useRef(false);
  const [editing, setEditing] = useState(false);
  const [historyOpen, setHistoryOpen] = useState(false);
  const tChat: Translate = (key, options) => t(`chat.${key}`, options ?? {});
  const id = fact.id ?? '';
  const label = fact.label ?? '';

  useEffect(() => {
    if (wasEditing.current && !editing) editRef.current?.focus();
    wasEditing.current = editing;
  }, [editing]);

  if (editing) {
    return (
      <li className="chat-memory__row">
        <FactForm fact={fact} onClose={() => setEditing(false)} />
      </li>
    );
  }
  return (
    <li className="chat-memory__row">
      <div className="chat-memory__text">
        <span className="chat-memory__label">{label}</span>
        <span className="chat-memory__value">{fact.value}</span>
        <span className="chat-memory__time">
          {t(`chat.memory.source.${fact.source ?? 'learned'}`)}
          {fact.updatedAt && (
            <>
              {' · '}
              <time dateTime={fact.updatedAt}>{formatFactTime(fact.updatedAt, now, tChat)}</time>
            </>
          )}
        </span>
      </div>
      <button
        ref={editRef}
        type="button"
        className="chat-memory__action"
        aria-label={t('chat.memory.edit.open', { label })}
        onClick={() => setEditing(true)}
      >
        <PencilSimple size={18} aria-hidden="true" />
      </button>
      <button
        type="button"
        className="chat-memory__action"
        aria-label={t('chat.memory.history.open', { label })}
        aria-expanded={historyOpen}
        aria-controls={historyId}
        onClick={() => setHistoryOpen((open) => !open)}
      >
        <ClockCounterClockwise size={18} aria-hidden="true" />
      </button>
      <button
        type="button"
        className="chat-memory__action chat-memory__action--delete"
        data-fact-delete={id}
        aria-label={t('chat.memory.deleteOne', { label })}
        aria-disabled={deleteBusy || undefined}
        aria-busy={deleting || undefined}
        onClick={onDelete}
      >
        <Trash size={18} weight="regular" aria-hidden="true" />
      </button>
      <div id={historyId} className="chat-memory__history" hidden={!historyOpen}>
        {historyOpen && <FactHistory factId={id} label={label} />}
      </div>
    </li>
  );
}
