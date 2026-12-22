import { useAuthToken } from '@flow-cortex/api-client';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Skeleton } from '../../../app/Skeleton';
import { accountIdOf } from '../../../lib/tokenAccount';
import '../chat.css';
import { ChatSectionNav } from '../ChatSectionNav';
import { DeleteAllMemoryDialog } from './DeleteAllMemoryDialog';
import { FactRow } from './FactRow';
import { groupByTopic } from './factTopics';
import './memory.css';
import { MemoryControls } from './MemoryControls';
import { useDeleteAllFacts, useDeleteFact, useMemoryFacts } from './useChatMemory';

const SKELETON_ROWS = 4;

/** Lets a member see, correct, export and delete what the assistant remembered about them, or switch it off. */
export function MemoryPage() {
  // Another account on this tab starts over: no open form or delete question of the one before it stays.
  return <Memory key={accountIdOf(useAuthToken())} />;
}

function Memory() {
  const { t } = useTranslation();
  const facts = useMemoryFacts();
  const removeOne = useDeleteFact();
  const removeAll = useDeleteAllFacts();
  const [confirmingAll, setConfirmingAll] = useState(false);
  // Where focus lands once a deleted row is gone: another row's button, else the heading ('').
  const [focusTarget, setFocusTarget] = useState<string | null>(null);
  const headingRef = useRef<HTMLHeadingElement>(null);
  const listRef = useRef<HTMLUListElement>(null);

  const groups = groupByTopic(facts.data?.items ?? []);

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

  const deleteOne = (id: string) => {
    if (!id || removeOne.isPending) return;
    const shown = groups.flatMap((group) => group.facts);
    const index = shown.findIndex((fact) => fact.id === id);
    const neighbour = shown[index + 1]?.id ?? shown[index - 1]?.id ?? '';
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
          <output className="chat-sr-only">
            {t('chat.memory.loading')}
          </output>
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
    if (groups.length === 0) return <p className="chat-memory__empty">{t('chat.memory.empty')}</p>;
    const now = new Date();
    return (
      <>
        {/* One list for all topics: a row that changes topic keeps its state and focus instead of remounting. */}
        <ul ref={listRef} className="chat-memory__list" aria-label={t('chat.memory.listLabel')}>
          {groups.flatMap(({ topic, facts: inTopic }) => [
            <li key={topic}>
              <h2>{t(`chat.memory.topics.${topic}`)}</h2>
            </li>,
            ...inTopic.map((fact) => (
              <FactRow
                key={fact.id}
                fact={fact}
                now={now}
                deleteBusy={removeOne.isPending}
                deleting={removeOne.isPending && removeOne.variables === fact.id}
                onDelete={() => deleteOne(fact.id ?? '')}
              />
            )),
          ])}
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
      </div>
      <ChatSectionNav />
      <p className="chat-memory__intro">{t('chat.memory.intro')}</p>
      {facts.data?.enabled === false && (
        <output className="chat-memory__off">
          {t('chat.memory.off')}
        </output>
      )}
      {facts.data && <MemoryControls memberEnabled={facts.data.memberEnabled !== false} />}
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
