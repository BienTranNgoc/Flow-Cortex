import { authHeaders, priceChatScript, unwrap } from '@flow-cortex/api-client';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../../lib/i18n';
import { chatProblemCode } from '../chatProblem';
import { chatKeys } from '../useConversations';
import { readEstimate } from './cardModel';
import { cardProblem } from './cardProblem';
import { useConfirmCard } from './useConfirmCard';

interface ScriptRunOptions {
  conversationId: string;
  messageId: string;
  /** The revision the server holds. */
  revision: number;
  /** The script is saved as shown and can run, so it has a price. */
  ready: boolean;
  /** Saves pending edits; resolves false when that failed. */
  flush: () => Promise<boolean>;
}

/** How a press on Run ended; after `stale` the price or the card has to be read again. */
export type RunOutcome = 'started' | 'refused' | 'stale' | 'ignored';

const isChanged = (error: unknown) => chatProblemCode(error) === 'chat-card-changed';

/** The price of a saved script, asked again for each revision, and the start of its video. */
export function useScriptRun({
  conversationId,
  messageId,
  revision,
  ready,
  flush,
}: ScriptRunOptions) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [starting, setStarting] = useState(false);
  const pressed = useRef(false);
  const confirm = useConfirmCard(conversationId, messageId);
  const priceKey = ['chat', 'script-price', conversationId, messageId, revision] as const;
  const quote = useQuery({
    queryKey: priceKey,
    queryFn: async () => {
      const estimate = readEstimate(
        await unwrap(priceChatScript(conversationId, messageId, { revision }, authHeaders())),
      );
      if (estimate === null) throw new Error('The script price has no total');
      return estimate;
    },
    enabled: ready,
    retry: false,
    // A new read would lock Run just as the member comes back to press it; a start checks the price.
    refetchOnWindowFocus: false,
  });

  const reloadThread = useCallback(
    () => queryClient.invalidateQueries({ queryKey: chatKeys.messages(conversationId) }),
    [conversationId, queryClient],
  );
  useEffect(() => {
    if (isChanged(quote.error)) void reloadThread();
  }, [quote.error, reloadThread]);

  const known = ready && !quote.isFetching;
  const price = known && !quote.isError ? (quote.data ?? null) : null;

  const start = async (acknowledgeCost: boolean): Promise<RunOutcome> => {
    if (pressed.current || price === null) return 'ignored';
    pressed.current = true;
    setStarting(true);
    try {
      if (!(await flush())) return 'stale';
      await confirm.mutateAsync({
        revision,
        agreedCredits: price.totalCredits,
        acknowledgeCost,
      });
      return 'started';
    } catch (failure) {
      const refused = cardProblem(failure, t, activeLocale());
      if (refused.kind === 'repriced' && refused.estimate !== null) {
        queryClient.setQueryData(priceKey, refused.estimate);
        return 'refused';
      }
      if (refused.kind !== 'repriced' && !isChanged(failure)) return 'refused';
      if (isChanged(failure)) void reloadThread();
      void queryClient.invalidateQueries({ queryKey: priceKey });
      return 'stale';
    } finally {
      pressed.current = false;
      setStarting(false);
    }
  };

  const refusal = confirm.isError ? cardProblem(confirm.error, t, activeLocale()) : null;
  // What was said about the price or the content of another revision no longer holds.
  const outdated =
    confirm.variables?.revision !== revision &&
    refusal?.kind !== 'expired' &&
    refusal?.kind !== 'alert';

  return {
    price,
    priceError: known && quote.isError ? quote.error : null,
    askPrice: () => void quote.refetch(),
    start,
    starting,
    started: confirm.isSuccess,
    problem: outdated ? null : refusal,
    /** The price the member accepted with the last press. */
    agreedCredits: confirm.variables?.agreedCredits ?? null,
    /** Forgets a refusal, once the member changes the script. */
    clearProblem: confirm.reset,
  };
}

export type ScriptRun = ReturnType<typeof useScriptRun>;
