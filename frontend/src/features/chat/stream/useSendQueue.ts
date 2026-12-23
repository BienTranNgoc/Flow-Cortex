import { useCallback, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { chatProblem, type ChatProblem } from '../chatProblem';
import { chatAccount, MAX_QUEUED, readQueue, writeQueue, type QueuedMessage } from '../chatStorage';
import { useSendMessage } from '../useConversations';

interface SendQueueOptions {
  conversationId: string;
  /** The thread as shown is current and no answer is running, so the next message can go. */
  ready: boolean;
  /** The latest answer failed: the queue waits until the member resumes it or a retry succeeds. */
  failed: boolean;
  /** Reads the thread again; settles once the shown thread holds what the last send did. */
  reload: () => Promise<unknown>;
}

export interface SendQueue {
  items: readonly QueuedMessage[];
  full: boolean;
  /** The key of the message on its way to the server; it can no longer be removed. */
  sendingKey: string | null;
  /** Waiting for the member: the answer failed or a queued message was refused. */
  held: boolean;
  problem: ChatProblem | null;
  add: (message: QueuedMessage) => void;
  remove: (key: string) => void;
  resume: () => void;
}

/**
 * Messages written while an answer runs, kept in the tab and sent one at a time, oldest first, while
 * their thread is open. A message leaves the queue only after the server took it; its key makes a
 * send repeated after a reload start nothing new. The queue belongs to the account it started with: once
 * another one is signed in, nothing more is sent or stored.
 */
export function useSendQueue({ conversationId, ready, failed, reload }: SendQueueOptions): SendQueue {
  const { t } = useTranslation();
  const send = useSendMessage(conversationId).mutateAsync;
  const [account] = useState(chatAccount);
  const [items, setItems] = useState(() => readQueue(conversationId));
  const itemsRef = useRef(items);
  const [sendingKey, setSendingKey] = useState<string | null>(null);
  const sending = useRef(false);
  const [problem, setProblem] = useState<ChatProblem | null>(null);
  const reloadRef = useRef(reload);
  reloadRef.current = reload;

  const change = useCallback(
    (next: QueuedMessage[]) => {
      itemsRef.current = next;
      writeQueue(conversationId, next, account);
      setItems(next);
    },
    [account, conversationId],
  );

  const add = useCallback(
    (message: QueuedMessage) => {
      if (itemsRef.current.length < MAX_QUEUED) change([...itemsRef.current, message]);
    },
    [change],
  );

  const remove = useCallback(
    (key: string) => {
      change(itemsRef.current.filter((item) => item.key !== key));
      // The refusal shown was about the head of the queue; without that message it no longer applies.
      setProblem(null);
    },
    [change],
  );

  const sendNext = useCallback(async () => {
    const next = itemsRef.current[0];
    if (!next || sending.current || chatAccount() !== account) return;
    sending.current = true;
    setSendingKey(next.key);
    setProblem(null);
    try {
      await send(next);
      change(itemsRef.current.filter((item) => item.key !== next.key));
    } catch (error) {
      const refusal = chatProblem(error, t);
      // Another tab started a turn: the reload below shows it, and the queue goes on after it.
      if (refusal.kind !== 'in-progress') setProblem(refusal);
    } finally {
      await reloadRef.current();
      sending.current = false;
      setSendingKey(null);
    }
  }, [account, change, send, t]);

  const held = items.length > 0 && (failed || problem !== null);
  const due = ready && !held && sendingKey === null && items.length > 0;
  useEffect(() => {
    if (due) void sendNext();
  }, [due, sendNext]);

  return {
    items,
    full: items.length >= MAX_QUEUED,
    sendingKey,
    held,
    problem,
    add,
    remove,
    resume: () => void sendNext(),
  };
}
