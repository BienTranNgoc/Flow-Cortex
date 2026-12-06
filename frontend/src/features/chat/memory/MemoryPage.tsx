import type { ChatMemoryFact } from '@flow-cortex/api-client';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { Skeleton } from '../../../app/Skeleton';
import '../chat.css';
import type { Translate } from '../history/sessionTime';
import { DeleteAllMemoryDialog } from './DeleteAllMemoryDialog';
import { formatFactTime } from './factTime';
import './memory.css';
import { useDeleteAllFacts, useDeleteFact, useMemoryFacts } from './useChatMemory';

const SKELETON_ROWS = 4;

function TrashIcon() {
  return (
    <svg viewBox="0 0 24 24" width="1.125em" height="1.125em" aria-hidden="true" focusable="false">
      <path
        d="M4 7h16M10 11v6M14 11v6M6 7l1 12a2 2 0 0 0 2 2h6a2 2 0 0 0 2-2l1-12M9 7V4h6v3"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.75"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

/** Lets a member see and delete what the assistant remembered about them. */
export function MemoryPage() {
  const { t } = useTranslation();
  const facts = useMemoryFacts();
  const removeOne = useDeleteFact();
  const removeAll = useDeleteAllFacts();
  const [confirmingAll, setConfirmingAll] = useState(false);
  // Where focus lands once a deleted row is gone: another row's button, else the heading ('').
  const [focusTarget, setFocusTarget] = useState<string | null>(null);
  const headingRef = useRef<HTMLHeadingElement>(null);
  const listRef = useRef<HTMLUListElement>(null);
  // The time helper names keys of the chat locale tree, which `t` addresses under `chat.`.
  const tChat: Translate = (key, options) => t(`chat.${key}`, options ?? {});

  const items: ChatMemoryFact[] = facts.data?.items ?? [];

  useEffect(() => {
    if (focusTarget === null) return;
    const next = focusTarget
      ? Array.from(listRef.current?.querySelectorAll<HTMLElement>('[data-fact-delete]') ?? []).find(
          (button) => button.dataset.factDelete === focusTarget,
        )
      : undefined;
    (next ?? headingRef.current)?.focus();
    setFocusTarget(null);
  }, [focusTarget]);

  const deleteOne = (index: number) => {
    const id = items[index]?.id ?? '';
    if (!id || removeOne.isPending) return;
    const neighbour = items[index + 1]?.id ?? items[index - 1]?.id ?? '';
    removeOne.mutate(id, { onSuccess: () => setFocusTarget(neighbour) });
  };

  const confirmDeleteAll = () => {
    removeAll.mutate(undefined, {
      onSuccess: () => {
        setConfirmingAll(false);
        setFocusTarget('');
      },
    });
  };

  const body = () => {
    if (facts.isPending) {
      return (
        <div aria-busy="true">
          <p role="status" className="chat-sr-only">
            {t('chat.memory.loading')}
          </p>
          <Skeleton shape="row" count={SKELETON_ROWS} />
        </div>
      );
    }
    if (facts.isError && !facts.data) {
      return (
        <div role="alert" className="chat-state">
          <p>{t('chat.memory.loadFailed')}</p>
          <button
            type="button"
            className="chat-button"
            aria-disabled={facts.isFetching || undefined}
            aria-busy={facts.isFetching || undefined}
            onClick={() => {
              if (!facts.isFetching) void facts.refetch();
            }}
          >
            {t('chat.memory.retry')}
          </button>
        </div>
      );
    }
    if (items.length === 0) return <p className="chat-memory__empty">{t('chat.memory.empty')}</p>;
    const now = new Date();
    return (
      <>
        <ul ref={listRef} className="chat-memory__list" aria-label={t('chat.memory.listLabel')}>
          {items.map((fact, index) => {
            const id = fact.id ?? '';
            const deleting = removeOne.isPending && removeOne.variables === id;
            return (
              <li key={id} className="chat-memory__row">
                <div className="chat-memory__text">
                  <span className="chat-memory__label">{fact.label}</span>
                  <span className="chat-memory__value">{fact.value}</span>
                  {fact.updatedAt && (
                    <time className="chat-memory__time" dateTime={fact.updatedAt}>
                      {formatFactTime(fact.updatedAt, now, tChat)}
                    </time>
                  )}
                </div>
                <button
                  type="button"
                  className="chat-memory__delete"
                  data-fact-delete={id}
                  aria-label={t('chat.memory.deleteOne', { label: fact.label ?? '' })}
                  aria-disabled={removeOne.isPending || undefined}
                  aria-busy={deleting || undefined}
                  onClick={() => deleteOne(index)}
                >
                  <TrashIcon />
                </button>
              </li>
            );
          })}
        </ul>
        {removeOne.isError && (
          <p role="alert" className="form-error">
            {t('chat.memory.deleteOneFailed')}
          </p>
        )}
        <div>
          <button
            type="button"
            className="chat-button chat-button--danger"
            onClick={() => {
              removeAll.reset();
              setConfirmingAll(true);
            }}
          >
            {t('chat.memory.deleteAll')}
          </button>
        </div>
      </>
    );
  };

  return (
    <div className="chat-memory">
      <div className="chat-memory__head">
        <h1 ref={headingRef} tabIndex={-1}>
          {t('chat.memory.title')}
        </h1>
        <Link to="/chat" className="chat-link">
          {t('chat.memory.toChat')}
        </Link>
      </div>
      <p className="chat-memory__intro">{t('chat.memory.intro')}</p>
      {facts.data?.enabled === false && (
        <p role="status" className="chat-memory__off">
          {t('chat.memory.off')}
        </p>
      )}
      {body()}
      <DeleteAllMemoryDialog
        open={confirmingAll}
        deleting={removeAll.isPending}
        failed={removeAll.isError}
        onKeep={() => setConfirmingAll(false)}
        onDelete={confirmDeleteAll}
      />
    </div>
  );
}
