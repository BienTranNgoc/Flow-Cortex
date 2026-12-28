import {
  ApiError,
  authHeaders,
  saveChatScript,
  unwrap,
  type ChatMessage,
} from '@flow-cortex/api-client';
import { useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useRef, useState } from 'react';
import { chatProblemCode } from '../chatProblem';
import { chatKeys } from '../useConversations';
import {
  draftOf,
  readScriptCard,
  toSaveBody,
  type ScriptCardModel,
  type ScriptDraft,
} from './scriptModel';

export const SAVE_DELAY_MS = 800;

export type SaveStatus = 'idle' | 'pending' | 'saving' | 'saved' | 'failed' | 'conflict';

/** Puts a card the server answered with into the cached thread, so a remount shows it. */
export function useStoreCardMessage(conversationId: string) {
  const queryClient = useQueryClient();
  return useCallback(
    (message: ChatMessage) => {
      queryClient.setQueryData<ChatMessage[]>(chatKeys.messages(conversationId), (current) =>
        current?.map((item) => (item.id === message.id ? message : item)),
      );
    },
    [conversationId, queryClient],
  );
}

/**
 * Holds the card's draft and saves it by itself: 800 ms after the last change, one request at a
 * time, and at once when the card goes away or the page is hidden. A failed save keeps the draft; a
 * refused one (saved elsewhere) reads the thread again and takes what is there. A thread read again
 * never replaces edits that are not saved yet.
 */
export function useScriptSave(conversationId: string, messageId: string, card: ScriptCardModel) {
  const queryClient = useQueryClient();
  const store = useStoreCardMessage(conversationId);
  const [draft, setDraft] = useState<ScriptDraft>(() => draftOf(card));
  const [status, setStatus] = useState<SaveStatus>('idle');
  const [error, setError] = useState<unknown>(null);
  const [settled, setSettled] = useState(0);
  const draftRef = useRef(draft);
  const revision = useRef(card.revision);
  const dirty = useRef(false);
  const changes = useRef(0);
  const forced = useRef(false);
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const running = useRef<Promise<boolean> | null>(null);

  const stopTimer = useCallback(() => {
    if (timer.current !== null) clearTimeout(timer.current);
    timer.current = null;
  }, []);

  /** Replaces the draft with a stored card. */
  const adopt = useCallback((stored: ScriptCardModel) => {
    revision.current = stored.revision;
    draftRef.current = draftOf(stored);
    setDraft(draftRef.current);
  }, []);

  /** Sends until nothing is left, or until the member is typing again and nobody is in a hurry. */
  const drain = useCallback(
    async (keepalive: boolean): Promise<boolean> => {
      while (dirty.current && (forced.current || timer.current === null)) {
        const sent = changes.current;
        setStatus('saving');
        try {
          const message = (await unwrap(
            saveChatScript(
              conversationId,
              messageId,
              toSaveBody(draftRef.current, revision.current),
              {
                ...authHeaders(),
                ...(keepalive ? { keepalive: true } : {}),
              },
            ),
          )) as ChatMessage;
          revision.current = readScriptCard(message.payload)?.revision ?? revision.current + 1;
          if (changes.current === sent) dirty.current = false;
          setError(null);
          store(message);
        } catch (failure) {
          if (
            failure instanceof ApiError &&
            failure.status === 409 &&
            chatProblemCode(failure) === 'chat-card-changed'
          ) {
            stopTimer();
            dirty.current = false;
            setStatus('conflict');
            const queryKey = chatKeys.messages(conversationId);
            await queryClient.invalidateQueries({ queryKey });
            // What was refused is gone: show the card as it is stored, even at the same revision
            // (set aside or replaced elsewhere).
            const fresh = readScriptCard(
              queryClient
                .getQueryData<ChatMessage[]>(queryKey)
                ?.find((item) => item.id === messageId)?.payload,
            );
            // `dirty` is set again when the member typed while the thread was read.
            if (fresh && !dirty.current) adopt(fresh);
          } else {
            setError(failure);
            setStatus('failed');
          }
          return false;
        }
      }
      setStatus(dirty.current ? 'pending' : 'saved');
      return !dirty.current;
    },
    [adopt, conversationId, messageId, queryClient, stopTimer, store],
  );

  const send = useCallback(
    (keepalive = false): Promise<boolean> => {
      if (running.current) return running.current;
      if (!dirty.current) return Promise.resolve(true);
      const request = drain(keepalive).finally(() => {
        running.current = null;
        forced.current = false;
        setSettled((count) => count + 1);
      });
      running.current = request;
      return request;
    },
    [drain],
  );

  /** Saves what is pending now; resolves false when it could not be saved. */
  const flush = useCallback(
    (keepalive = false): Promise<boolean> => {
      stopTimer();
      forced.current = true;
      if (!running.current && !dirty.current) forced.current = false;
      return send(keepalive);
    },
    [send, stopTimer],
  );

  const edit = useCallback(
    (change: (current: ScriptDraft) => ScriptDraft) => {
      draftRef.current = change(draftRef.current);
      setDraft(draftRef.current);
      changes.current += 1;
      dirty.current = true;
      setError(null);
      setStatus('pending');
      stopTimer();
      timer.current = setTimeout(() => {
        timer.current = null;
        void send();
      }, SAVE_DELAY_MS);
    },
    [send, stopTimer],
  );

  useEffect(() => {
    if (dirty.current || running.current || card.revision <= revision.current) return;
    adopt(card);
  }, [adopt, card, settled]);

  const flushRef = useRef(flush);
  flushRef.current = flush;
  useEffect(() => {
    const hidden = () => {
      if (document.visibilityState === 'hidden') void flushRef.current(true);
    };
    const leaving = () => void flushRef.current(true);
    document.addEventListener('visibilitychange', hidden);
    window.addEventListener('pagehide', leaving);
    return () => {
      document.removeEventListener('visibilitychange', hidden);
      window.removeEventListener('pagehide', leaving);
      void flushRef.current();
    };
  }, []);

  // The revision only changes together with the status or the draft, so a render never shows an old one.
  return { draft, edit, flush, status, error, revision: revision.current };
}
