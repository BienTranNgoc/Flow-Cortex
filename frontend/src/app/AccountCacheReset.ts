import { useAuthToken } from '@flow-cortex/api-client';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';
import { clearUploads } from '../features/assets/uploadQueue';
import { clearChatStorage } from '../features/chat/chatStorage';
import { clearDubDrafts } from '../features/workflow/dubDraft';
import { accountIdOf } from '../lib/tokenAccount';

/**
 * Calls `onLeave` when the signed-in account changes after one was signed in (sign-out, or
 * another account's token), and `onGuestSignIn` when a guest session gets an account. A refresh that
 * rotates the token of the same account does not count.
 */
export function useAccountLeft(onLeave: () => void, onGuestSignIn?: () => void) {
  const token = useAuthToken();
  const account = accountIdOf(token) ?? token;
  const previous = useRef(account);
  const latest = useRef({ onLeave, onGuestSignIn });
  latest.current = { onLeave, onGuestSignIn };

  useEffect(() => {
    if (previous.current === account) return;
    const hadAccount = previous.current !== null;
    previous.current = account;
    if (hadAccount) latest.current.onLeave();
    else latest.current.onGuestSignIn?.();
  }, [account]);
}

/**
 * Empties the query cache, the upload queue and the chat drafts and queues kept in the tab when the
 * account is left, so no screen shows the previous account's data and nothing is sent for it. Unsent
 * dub lines outlive a lost session, for the same member to go on with; they leave at sign-out and
 * when another account signs in. When a guest signs in, only the features are read again: the answer
 * depends on the member.
 */
export function AccountCacheReset() {
  const queryClient = useQueryClient();
  useAccountLeft(
    () => {
      queryClient.clear();
      clearChatStorage();
      clearUploads();
    },
    () => {
      const guestFeatures = { queryKey: ['features'] };
      // Cancelled first: a guest answer still on its way would otherwise count as the fresh one.
      void queryClient
        .cancelQueries(guestFeatures)
        .then(() => queryClient.invalidateQueries(guestFeatures));
    },
  );
  const account = accountIdOf(useAuthToken());
  useEffect(() => {
    if (account !== null) clearDubDrafts(account);
  }, [account]);
  return null;
}
