import type { RunResponse } from '@flow-cortex/api-client';
import { useQueries, useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useMemo, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { isLiveRunStatus } from '../workflow/useRunEvents';
import { threadRunIds } from './cards/cardModel';
import { loadsUnasked, useFinishedRuns } from './cards/finishedRuns';
import { runQueryOptions } from './cards/runQuery';
import { isWritingScript } from './cards/scriptModel';
import { chatProblem } from './chatProblem';
import { chatTopics } from './stream/topicSet';
import { useChatStream } from './stream/useChatStream';
import { useSendQueue } from './stream/useSendQueue';
import { useStopTurn } from './stream/useStopTurn';
import { Composer } from './Composer';
import { MessageItem } from './MessageItem';
import { QueuedMessages } from './QueuedMessages';
import { invalidateConversationViews, useMessages, useSendMessage } from './useConversations';

interface ThreadPaneProps {
  conversationId: string;
  chatEnabled: boolean;
}

function NotFound() {
  const { t } = useTranslation();
  return (
    <div className="chat-state" role="alert">
      <p>{t('chat.problems.notFound')}</p>
      <Link to="/chat" className="chat-link">
        {t('chat.problems.startNew')}
      </Link>
    </div>
  );
}

export function ThreadPane({ conversationId, chatEnabled }: Readonly<ThreadPaneProps>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const messages = useMessages(conversationId);
  const send = useSendMessage(conversationId);
  const stop = useStopTurn(conversationId);
  const endRef = useRef<HTMLDivElement>(null);
  const logRef = useRef<HTMLDivElement>(null);
  const items = useMemo(() => messages.data ?? [], [messages.data]);
  const lastIndex = items.length - 1;
  const lastStatus = items[lastIndex]?.status;

  const runIds = useMemo(() => threadRunIds(items), [items]);
  const listedStatus = useFinishedRuns(items);
  const runs = useQueries({
    queries: runIds.map((runId) => ({
      ...runQueryOptions(runId),
      enabled: ({ state }: { state: { data: RunResponse | undefined } }) =>
        loadsUnasked(listedStatus(runId), state.data),
    })),
    combine: (results) =>
      results.map((result, index) => ({
        runId: runIds[index] ?? '',
        status: result.data?.status,
        hasRunningStep: result.data?.steps?.some((step) => step.status === 'running') ?? false,
      })),
  });
  const { topics } = useMemo(() => chatTopics(conversationId, runs), [conversationId, runs]);
  const liveRunIds = useMemo(
    () =>
      runs
        .filter((run) => isLiveRunStatus(run.status) || Boolean(run.hasRunningStep))
        .map((run) => run.runId),
    [runs],
  );
  const liveRunsRef = useRef(liveRunIds);
  liveRunsRef.current = liveRunIds;
  const refetchRun = useCallback(
    (runId: string) => void queryClient.refetchQueries({ queryKey: ['runs', runId], exact: true }),
    [queryClient],
  );
  const refetchMessages = messages.refetch;
  // Runs past the hub's topic cap get no events, so every reload refreshes all the runs still changing.
  const reload = useCallback(
    () =>
      Promise.all([
        refetchMessages(),
        ...liveRunsRef.current.map((runId) => queryClient.refetchQueries({ queryKey: ['runs', runId], exact: true })),
      ]),
    [refetchMessages, queryClient],
  );
  const live = useChatStream({ topics, messages: messages.data, reload, refetchRun });

  const lastId = items[lastIndex]?.id;
  const streamedLength = lastId === undefined ? 0 : (live[lastId]?.length ?? 0);

  useEffect(() => {
    endRef.current?.scrollIntoView?.({ block: 'end' });
  }, [items.length, lastStatus, streamedLength]);

  // The answer's terminal write sets the row preview without bumping last activity, and no list
  // write follows it, so the sidebar's preview stays the question until this refresh.
  const last = items[lastIndex];
  const answerId = last?.role === 'assistant' ? last.id : undefined;
  const answerStatus = last?.role === 'assistant' ? last.status : undefined;
  const previousAnswer = useRef<{ id: string | undefined; status: string | undefined }>({ id: undefined, status: undefined });
  useEffect(() => {
    const before = previousAnswer.current;
    previousAnswer.current = { id: answerId, status: answerStatus };
    if (before.status === 'streaming' && before.id === answerId && answerStatus && answerStatus !== 'streaming') {
      void invalidateConversationViews(queryClient);
    }
  }, [answerId, answerStatus, queryClient]);

  // A card proposed mid-turn sits after the answer still being written, so the last row is not enough.
  const streamingId = items.find((message) => message.status === 'streaming')?.id;
  const answering = streamingId !== undefined;
  const writingScript = items.some(
    (message) => message.status === 'streaming' && isWritingScript(message.payload),
  );
  const lastAnswer = items.filter((message) => message.role === 'assistant' && message.kind === 'text').at(-1);
  const current = messages.isSuccess && !messages.isFetching && !answering && !send.isPending;
  const queue = useSendQueue({
    conversationId,
    ready: chatEnabled && current,
    failed: lastAnswer?.status === 'failed',
    reload: refetchMessages,
  });
  const queueing = answering || queue.items.length > 0;

  const loadProblem = messages.error ? chatProblem(messages.error, t) : null;
  const sendProblem = send.error ? chatProblem(send.error, t) : null;
  if (loadProblem?.kind === 'not-found' || sendProblem?.kind === 'not-found') return <NotFound />;

  const chatOff = !chatEnabled || sendProblem?.kind === 'disabled';

  return (
    <>
      <div className="chat-thread">
        {messages.isPending && (
          <BusyRegion label={t('chat.thread.loading')}>
            <Skeleton shape="row" count={3} />
          </BusyRegion>
        )}
        {loadProblem && (
          <div className="chat-state" role="alert">
            <p>{t('chat.thread.loadFailed')}</p>
            <button type="button" className="chat-button" onClick={() => void messages.refetch()}>
              {t('chat.thread.retry')}
            </button>
          </div>
        )}
        {messages.isSuccess && items.length === 0 && (
          <p className="chat-thread__empty">{t('chat.thread.empty')}</p>
        )}
        <div ref={logRef} role="log" aria-live="polite" aria-label={t('chat.thread.log')} tabIndex={-1}>
          <ol className="chat-log">
            {items.map((message, index) => (
              <MessageItem
                key={message.id ?? message.seq}
                isLast={index === lastIndex}
                answering={answering}
                writingScript={writingScript}
                canEdit={!chatOff && !answering && !send.isPending && queue.sendingKey === null}
                onEdited={() => logRef.current?.focus()}
                conversationId={conversationId}
                message={message}
                listedStatus={listedStatus}
                liveText={message.id === undefined ? undefined : live[message.id]}
              />
            ))}
          </ol>
        </div>
        <div ref={endRef} />
      </div>
      {chatOff ? (
        <output className="chat-off">{t('chat.problems.off')}</output>
      ) : (
        <>
          <QueuedMessages queue={queue} blocked={!current} />
          <Composer
            draftId={conversationId}
            busy={answering}
            queueing={queueing}
            queueFull={queue.full}
            sending={send.isPending}
            problem={sendProblem}
            onSend={async (text, key, attachments) => {
              if (queueing) queue.add({ text, key, attachments });
              else await send.mutateAsync({ text, key, attachments });
            }}
            onStop={() => {
              if (streamingId) stop.mutate(streamingId);
            }}
            stopping={stop.isPending}
          />
        </>
      )}
    </>
  );
}
