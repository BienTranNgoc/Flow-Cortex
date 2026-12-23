import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ApiError,
  deleteAllChatMemory,
  deleteChatMemoryFact,
  downloadFile,
  editChatMemoryFact,
  getChatOpening,
  getExportChatMemoryUrl,
  listChatMemory,
  listChatMemoryFactVersions,
  restoreChatMemoryFactVersion,
  saveChatMemorySettings,
  type ChatMemoryFactEdit,
  type ChatMemoryList,
} from '@flow-cortex/api-client';
import { saveTextFile } from '../../workflow/browser';
import { requestInit, unwrapChat } from '../useConversations';

export const memoryKeys = {
  facts: ['chat', 'memory'] as const,
  /** Under `facts`, so whatever marks the facts stale marks their versions too. */
  versions: (id: string) => ['chat', 'memory', 'versions', id] as const,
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

/** What a fact said before each change, newest first. */
export function useFactVersions(id: string) {
  return useQuery({
    queryKey: memoryKeys.versions(id),
    queryFn: () => unwrapChat(listChatMemoryFactVersions(id, requestInit())),
  });
}

/** Rewrites a fact; done once the list was read back, since the changed fact moves to the top of its topic. */
export function useEditFact() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ id, edit }: { id: string; edit: ChatMemoryFactEdit }) =>
      unwrapChat(editChatMemoryFact(id, edit, requestInit())),
    onSettled: () => queryClient.invalidateQueries({ queryKey: memoryKeys.facts }),
  });
}

/** Brings an earlier text back; the text it replaces becomes a version, so the versions are read again too. */
export function useRestoreVersion() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) =>
      unwrapChat(restoreChatMemoryFactVersion(id, version, requestInit())),
    onSettled: () => queryClient.invalidateQueries({ queryKey: memoryKeys.facts }),
  });
}

/** The member's own switch: off stops learning and using facts, and keeps the ones there are. */
export function useMemorySwitch() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (enabled: boolean) => unwrapChat(saveChatMemorySettings({ enabled }, requestInit())),
    onSuccess: ({ enabled }) => {
      queryClient.setQueryData<ChatMemoryList>(memoryKeys.facts, (list) =>
        list ? { ...list, memberEnabled: enabled } : list,
      );
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: memoryKeys.facts }),
  });
}

/** Saves every fact with its versions as a JSON file. */
export function useExportMemory() {
  return useMutation({
    mutationFn: async () => {
      const { status, blob, fileName, problem } = await downloadFile(getExportChatMemoryUrl(), requestInit());
      if (!blob) throw new ApiError(status, problem);
      saveTextFile(fileName ?? 'nodi-memory.json', await blob.text());
    },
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
