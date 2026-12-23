import {
  ApiError,
  authHeaders,
  deleteDubRule,
  getWordingSuggestions,
  listDubRules,
  saveDubRule,
  unwrap,
  type DubRuleResponse,
  type SaveDubRuleRequest,
  type WordingPairResponse,
  type WordingSuggestionsResponse,
} from '@flow-cortex/api-client';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

const RULES_KEY = ['dub-rules'];
const suggestionsKey = (runId: string) => ['runs', runId, 'wording-suggestions'];

/** How to take back a decision made on this visit. */
type Undo =
  { kind: 'remembered' | 'declined'; id: string } | { kind: 'replaced'; previous: string };

export interface SuggestedPair extends WordingPairResponse {
  undo?: Undo;
}

interface Suggestions extends WordingSuggestionsResponse {
  pairs: SuggestedPair[];
}

export type WordingAction = 'remember' | 'replace' | 'decline' | 'undo';

const saveRule = (body: SaveDubRuleRequest) => unwrap(saveDubRule(body, authHeaders()));

/** An entry that is already gone counts as deleted. */
async function removeRule(id: string): Promise<void> {
  try {
    await unwrap(deleteDubRule(id, authHeaders()));
  } catch (error) {
    if (!(error instanceof ApiError && error.status === 404)) throw error;
  }
}

/** The cached copy carries the undo steps, so only opening the page again reads the pairs anew. */
export function useWordingSuggestionsQuery(runId: string) {
  return useQuery({
    queryKey: suggestionsKey(runId),
    queryFn: (): Promise<Suggestions> => unwrap(getWordingSuggestions(runId, authHeaders())),
    refetchInterval: (query) => (query.state.data?.status === 'looking' ? 2000 : false),
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  });
}

/** Sends one decision and returns the pair as it stands afterwards. */
async function decide(pair: SuggestedPair, action: WordingAction): Promise<SuggestedPair> {
  const { zh, vi, current, declined, undo } = pair;
  if (action === 'undo') {
    if (!undo) return pair;
    if (undo.kind === 'replaced') {
      await saveRule({ zh, vi: undo.previous, replace: true });
      return { zh, vi, declined, current: undo.previous };
    }
    await removeRule(undo.id);
    return undo.kind === 'remembered'
      ? { zh, vi, declined, current: null }
      : { zh, vi, current, declined: false };
  }
  if (action === 'decline') {
    const { id } = await saveRule({ zh, vi, declined: true });
    return { zh, vi, current, declined: true, undo: { kind: 'declined', id } };
  }
  const { id } = await saveRule(action === 'replace' ? { zh, vi, replace: true } : { zh, vi });
  return {
    zh,
    vi,
    declined: false,
    current: vi,
    undo:
      action === 'replace' && current !== null
        ? { kind: 'replaced', previous: current }
        : { kind: 'remembered', id },
  };
}

/** A phrase has one remembered wording, so a change shows on every pair with that phrase. */
function withDecision(pairs: SuggestedPair[], changed: SuggestedPair): SuggestedPair[] {
  return pairs.map((pair) => {
    if (pair.zh !== changed.zh) return pair;
    if (pair.vi === changed.vi) return changed;
    if (pair.current === changed.current) return pair;
    const { undo, ...rest } = pair;
    return {
      ...rest,
      current: changed.current,
      ...(undo?.kind === 'declined' ? { undo } : {}),
    };
  });
}

export function useDecideMutation(runId: string) {
  const queryClient = useQueryClient();
  const queryKey = suggestionsKey(runId);
  return useMutation({
    mutationFn: ({ pair, action }: { pair: SuggestedPair; action: WordingAction }) =>
      decide(pair, action),
    onMutate: () => queryClient.cancelQueries({ queryKey }),
    onSuccess: (changed) => {
      queryClient.setQueryData<Suggestions>(
        queryKey,
        (old) => old && { ...old, pairs: withDecision(old.pairs, changed) },
      );
    },
    onError: (error) =>
      // The phrase got another wording elsewhere; read which one.
      error instanceof ApiError && error.status === 409
        ? queryClient.invalidateQueries({ queryKey })
        : undefined,
  });
}

export function useDubRulesQuery() {
  return useQuery({
    queryKey: RULES_KEY,
    queryFn: () => unwrap(listDubRules(authHeaders())),
  });
}

/** Remembers a wording; the answer takes the place of whatever the server dropped for it. */
export function useRememberMutation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: { zh: string; vi: string; replace?: boolean }) => saveRule(body),
    onMutate: () => queryClient.cancelQueries({ queryKey: RULES_KEY }),
    onSuccess: (saved) => {
      queryClient.setQueryData<DubRuleResponse[]>(
        RULES_KEY,
        (old) =>
          old && [
            saved,
            ...old.filter(
              (rule) => rule.zh !== saved.zh || (rule.declined && rule.vi !== saved.vi),
            ),
          ],
      );
    },
  });
}

export function useDeleteRuleMutation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: removeRule,
    onMutate: () => queryClient.cancelQueries({ queryKey: RULES_KEY }),
    onSuccess: (_, id) => {
      queryClient.setQueryData<DubRuleResponse[]>(RULES_KEY, (old) =>
        old?.filter((rule) => rule.id !== id),
      );
    },
  });
}
