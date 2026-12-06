import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ApiError,
  deleteAllChatMemory,
  deleteChatMemoryFact,
  getChatOpening,
  listChatMemory,
  type ChatMemoryList,
} from '@flow-cortex/api-client';
import { requestInit, unwrapChat } from '../useConversations';

export const memoryKeys = {
  facts: ['chat', 'memory'] as const,
  opening: ['chat', 'opening'] as const,
};

const OPENING_STALE_MS = 5 * 60_000;

/** What Nodi remembers, newest first as the server sends it, with whether it is still learning. */
export function useMemoryFacts() {
  return useQuery({
    queryKey: memoryKeys.facts,
    queryFn: () => unwrapChat(listChatMemory(requestInit())),
  });
}

/** A 404 means the fact is already gone, which is what the member asked for; either way the list is refetched. */
export function useDeleteFact() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (id: string) => {
      try {
        await unwrapChat(deleteChatMemoryFact(id, requestInit()));
      } catch (error) {
        if (!(error instanceof ApiError && error.status === 404)) throw error;
      }
    },
    onSuccess: (_, id) => {
      queryClient.setQueryData<ChatMemoryList>(memoryKeys.facts, (list) =>
        list ? { ...list, items: (list.items ?? []).filter((fact) => fact.id !== id) } : list,
      );
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: memoryKeys.facts }),
  });
}

export function useDeleteAllFacts() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: () => unwrapChat(deleteAllChatMemory(requestInit())),
    onSuccess: () => {
      queryClient.setQueryData<ChatMemoryList>(memoryKeys.facts, (list) => (list ? { ...list, items: [] } : list));
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: memoryKeys.facts }),
  });
}

/** The member's stage for the empty new thread's greeting. */
export function useOpening() {
  return useQuery({
    queryKey: memoryKeys.opening,
    queryFn: () => unwrapChat(getChatOpening(requestInit())),
    staleTime: OPENING_STALE_MS,
  });
}
