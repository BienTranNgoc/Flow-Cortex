import {
  authHeaders,
  createCommunityPost,
  createCommunityReply,
  deleteCommunityPost,
  deleteCommunityReply,
  editCommunityPost,
  getCommunityPost,
  likeCommunityPost,
  listCommunityPosts,
  listCommunityReplies,
  reportCommunityPost,
  reportCommunityReply,
  saveCommunityPost,
  unlikeCommunityPost,
  unsaveCommunityPost,
  unwrap,
  type CommunityPost,
  type CommunityPostPage,
  type CommunityReportRequest,
} from '@flow-cortex/api-client';
import {
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
  type InfiniteData,
  type QueryClient,
} from '@tanstack/react-query';
import { uploadProfileImage } from '../profile/useProfileImages';
import { COMMUNITY_KEY, nextCursor } from './useCommunity';

export const FEED_SORTS = ['newest', 'following', 'popular', 'saved'] as const;
export type FeedSort = (typeof FEED_SORTS)[number];

const POSTS_KEY = [...COMMUNITY_KEY, 'posts'] as const;
const FEED_KEY = [...POSTS_KEY, 'feed'] as const;
const postKey = (id: string) => [...POSTS_KEY, 'one', id] as const;
const repliesKey = (id: string) => [...POSTS_KEY, 'replies', id] as const;

type Feed = InfiniteData<CommunityPostPage>;

/** Applies `change` to the post wherever it is cached; null takes it out of the feeds. */
function patchPost(
  queryClient: QueryClient,
  id: string,
  change: (post: CommunityPost) => CommunityPost | null,
) {
  queryClient.setQueriesData<Feed>({ queryKey: FEED_KEY }, (feed) =>
    feed && {
      ...feed,
      pages: feed.pages.map((page) => ({
        ...page,
        items: page.items.flatMap((post) => (post.id === id ? (change(post) ?? []) : [post])),
      })),
    },
  );
  queryClient.setQueryData<CommunityPost>(postKey(id), (post) =>
    post ? (change(post) ?? undefined) : undefined,
  );
}

/** A post that lost likes between two pages of the popular order would come back; its first place stays. */
function withoutRepeats(feed: Feed): Feed {
  const seen = new Set<string>();
  return {
    ...feed,
    pages: feed.pages.map((page) => ({
      ...page,
      items: page.items.filter((post) => !seen.has(post.id) && seen.add(post.id)),
    })),
  };
}

export function useFeed(sort: FeedSort) {
  return useInfiniteQuery({
    queryKey: [...FEED_KEY, sort],
    queryFn: ({ pageParam }) =>
      unwrap(
        listCommunityPosts(
          pageParam === null ? { sort } : { sort, cursor: pageParam },
          authHeaders(),
        ),
      ),
    initialPageParam: null as string | null,
    getNextPageParam: nextCursor,
    select: withoutRepeats,
  });
}

export function usePost(id: string) {
  return useQuery({
    queryKey: postKey(id),
    queryFn: () => unwrap(getCommunityPost(id, authHeaders())),
  });
}

export function useReplies(postId: string) {
  return useInfiniteQuery({
    queryKey: repliesKey(postId),
    queryFn: ({ pageParam }) =>
      unwrap(
        listCommunityReplies(
          postId,
          pageParam === null ? {} : { cursor: pageParam },
          authHeaders(),
        ),
      ),
    initialPageParam: null as string | null,
    getNextPageParam: nextCursor,
  });
}

export interface NewPost {
  readonly body: string;
  readonly images: readonly File[];
  readonly workflowId: string | null;
}

/** Uploads the images in order, then publishes; a failed upload publishes nothing. */
export function useCreatePost() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ body, images, workflowId }: NewPost) => {
      const imageUploadIds: string[] = [];
      for (const image of images) imageUploadIds.push(await uploadProfileImage(image, image.name));
      return unwrap(
        createCommunityPost(
          { body, imageUploadIds, ...(workflowId && { workflowId }) },
          authHeaders(),
        ),
      );
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: FEED_KEY }),
  });
}

export function useEditPost(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: string) => unwrap(editCommunityPost(id, { body }, authHeaders())),
    onSuccess: (saved) => patchPost(queryClient, id, () => saved),
  });
}

export function useDeletePost(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: () => unwrap(deleteCommunityPost(id, authHeaders())),
    onSuccess: () => patchPost(queryClient, id, () => null),
  });
}

export function useSetLiked(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (liked: boolean) =>
      unwrap((liked ? likeCommunityPost : unlikeCommunityPost)(id, authHeaders())),
    onSuccess: (_done, liked) =>
      patchPost(queryClient, id, (post) =>
        post.liked === liked
          ? post
          : { ...post, liked, likeCount: post.likeCount + (liked ? 1 : -1) },
      ),
  });
}

/** The saved list itself is read again, because a post enters or leaves it. */
export function useSetSaved(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (saved: boolean) =>
      unwrap((saved ? saveCommunityPost : unsaveCommunityPost)(id, authHeaders())),
    onSuccess: (_done, saved) => {
      patchPost(queryClient, id, (post) => ({ ...post, saved }));
      return queryClient.invalidateQueries({ queryKey: [...FEED_KEY, 'saved'] });
    },
  });
}

/** Reports the post, or the reply under it when one is named. Repeating a report is harmless on the server. */
export function useReportContent(postId: string, replyId?: string) {
  return useMutation({
    mutationFn: async (body: CommunityReportRequest): Promise<void> => {
      if (replyId) await unwrap(reportCommunityReply(postId, replyId, body, authHeaders()));
      else await unwrap(reportCommunityPost(postId, body, authHeaders()));
    },
  });
}

export function useAddReply(postId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: string) => unwrap(createCommunityReply(postId, { body }, authHeaders())),
    onSuccess: () => {
      patchPost(queryClient, postId, (post) => ({ ...post, replyCount: post.replyCount + 1 }));
      return queryClient.invalidateQueries({ queryKey: repliesKey(postId) });
    },
  });
}

export function useDeleteReply(postId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (replyId: string) =>
      unwrap(deleteCommunityReply(postId, replyId, authHeaders())),
    onSuccess: () => {
      patchPost(queryClient, postId, (post) => ({ ...post, replyCount: post.replyCount - 1 }));
      return queryClient.invalidateQueries({ queryKey: repliesKey(postId) });
    },
  });
}
