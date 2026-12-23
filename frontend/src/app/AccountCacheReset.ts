import { useAuthToken } from '@flow-cortex/api-client';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';
import { clearChatStorage } from '../features/chat/chatStorage';
import { clearDubDrafts } from '../features/workflow/dubDraft';
import { accountIdOf } from '../lib/tokenAccount';

/**
 * Calls `onLeave` when the signed-in account changes after one was signed in (sign-out, or
 * another account's token). Signing in from a guest session and a refresh that rotates the token
 * of the same account do not count.
 */
export function useAccountLeft(onLeave: () => void) {
  const token = useAuthToken();
  const account = accountIdOf(token) ?? token;
  const previous = useRef(account);
  const latest = useRef(onLeave);
  latest.current = onLeave;

  useEffect(() => {
    if (previous.current === account) return;
    const hadAccount = previous.current !== null;
    previous.current = account;
    if (hadAccount) latest.current();
  }, [account]);
}

/**
 * Empties the query cache, and the chat drafts, chat queues and unsent dub lines kept in the tab,
 * when the account is left, so no screen shows the previous account's data.
 */
export function AccountCacheReset() {
  const queryClient = useQueryClient();
  useAccountLeft(() => {
    queryClient.clear();
    clearChatStorage();
    clearDubDrafts();
  });
  return null;
}
