import {
  ApiError,
  authHeaders,
  blockCommunityMember,
  downloadFile,
  followCommunityMember,
  getCommunityMember,
  getGetCommunityMemberAvatarUrl,
  getOwnCommunityProfile,
  listCommunityBlocks,
  listCommunityFollowers,
  listCommunityFollowing,
  listCommunityMemberWorkflows,
  saveOwnCommunityProfile,
  unblockCommunityMember,
  unfollowCommunityMember,
  unwrap,
  useAuthToken,
  useSessionReady,
  type SaveCommunityProfile,
} from '@flow-cortex/api-client';
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useFeatures } from '../../app/useFeatures';

export type MemberSide = 'followers' | 'following';

export const COMMUNITY_KEY = ['community'] as const;
const OWN_KEY = [...COMMUNITY_KEY, 'me'] as const;
const BLOCKS_KEY = [...COMMUNITY_KEY, 'blocks'] as const;

/** A member's data differs for a visitor, so signing in on the page reads it again. */
const memberKey = (username: string, signedIn: boolean) =>
  [...COMMUNITY_KEY, 'member', username, signedIn] as const;

const pageParams = (cursor: string | null) => (cursor === null ? {} : { cursor });

/** The server sends null on the last page; the generated type only knows a missing one. */
export const nextCursor = (page: { readonly nextCursor?: string | null | undefined }) =>
  page.nextCursor ?? undefined;

/** The refusal code of a community answer, when it carries one. */
export function refusalCode(error: unknown): string | undefined {
  const problem = error instanceof ApiError ? error.problem : undefined;
  const code = (problem as { code?: unknown } | undefined)?.code;
  return typeof code === 'string' ? code : undefined;
}

export function useCommunityMember(username: string) {
  const signedIn = useAuthToken() !== null;
  const ready = useSessionReady();
  return useQuery({
    queryKey: memberKey(username, signedIn),
    queryFn: () => unwrap(getCommunityMember(username, authHeaders())),
    enabled: ready && username !== '',
  });
}

export function useMemberWorkflows(username: string) {
  const signedIn = useAuthToken() !== null;
  return useInfiniteQuery({
    queryKey: [...memberKey(username, signedIn), 'workflows'],
    queryFn: ({ pageParam }) =>
      unwrap(listCommunityMemberWorkflows(username, pageParams(pageParam), authHeaders())),
    initialPageParam: null as string | null,
    getNextPageParam: nextCursor,
  });
}

export function useMemberList(username: string, side: MemberSide) {
  const signedIn = useAuthToken() !== null;
  const read = side === 'followers' ? listCommunityFollowers : listCommunityFollowing;
  return useInfiniteQuery({
    queryKey: [...memberKey(username, signedIn), side],
    queryFn: ({ pageParam }) => unwrap(read(username, pageParams(pageParam), authHeaders())),
    initialPageParam: null as string | null,
    getNextPageParam: nextCursor,
  });
}

/** The image as an object URL: the route needs the bearer, which an `<img src>` cannot send. */
export function useMemberAvatar(username: string, hasAvatar: boolean): string | undefined {
  const signedIn = useAuthToken() !== null;
  const { data: blob } = useQuery({
    queryKey: [...memberKey(username, signedIn), 'avatar'],
    queryFn: async () => {
      const result = await downloadFile(getGetCommunityMemberAvatarUrl(username), authHeaders());
      return result.blob ?? null;
    },
    enabled: hasAvatar,
    staleTime: 5 * 60_000,
  });
  const [url, setUrl] = useState<string>();
  useEffect(() => {
    if (!blob) return;
    const created = URL.createObjectURL(blob);
    setUrl(created);
    return () => {
      setUrl(undefined);
      URL.revokeObjectURL(created);
    };
  }, [blob]);
  return url;
}

/** Follows or unfollows; every list and count that could mention it is read again. */
export function useSetFollowing(username: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (follow: boolean) =>
      follow
        ? unwrap(followCommunityMember(username, authHeaders()))
        : unwrap(unfollowCommunityMember(username, authHeaders())),
    onSettled: () => queryClient.invalidateQueries({ queryKey: COMMUNITY_KEY }),
  });
}

/** The caller decides when to read again: the page of a blocked member is gone at once. */
export function useBlockMember() {
  return useMutation({
    mutationFn: (username: string) => unwrap(blockCommunityMember(username, authHeaders())),
  });
}

export function useUnblockMember() {
  return useMutation({
    mutationFn: (blockId: string) => unwrap(unblockCommunityMember(blockId, authHeaders())),
  });
}

export function useReloadCommunity() {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: COMMUNITY_KEY });
}

export function useBlockedMembers() {
  return useInfiniteQuery({
    queryKey: BLOCKS_KEY,
    queryFn: ({ pageParam }) => unwrap(listCommunityBlocks(pageParams(pageParam), authHeaders())),
    initialPageParam: null as string | null,
    getNextPageParam: nextCursor,
  });
}

/** The signed-in member's own page settings; idle for a visitor and while the feature is off. */
export function useOwnCommunityProfile() {
  const { community } = useFeatures();
  const signedIn = useAuthToken() !== null;
  return useQuery({
    queryKey: OWN_KEY,
    queryFn: () => unwrap(getOwnCommunityProfile(authHeaders())),
    enabled: community && signedIn,
  });
}

export function useSaveOwnCommunityProfile() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: SaveCommunityProfile) =>
      unwrap(saveOwnCommunityProfile(body, authHeaders())),
    onSuccess: (saved) => {
      queryClient.setQueryData(OWN_KEY, saved);
      return queryClient.invalidateQueries({ queryKey: [...COMMUNITY_KEY, 'member'] });
    },
  });
}
