import type { CommunityAuthor, CommunityPost } from '@flow-cortex/api-client';
import { BookmarkSimple, ChatCircle, FlowArrow, Heart, LinkSimple } from '@phosphor-icons/react';
import { useId, useState, type FormEvent, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { formatDateTime, formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { failureMessage } from '../auth/useAuth';
import { ConfirmDialog } from '../drive/shared/ConfirmDialog';
import { MemberAvatar } from './MemberAvatar';
import { MAX_POST } from './PostComposer';
import { ReportContentButton } from './ReportContentButton';
import { refusalCode } from './useCommunity';
import { useDeletePost, useEditPost, useSetLiked, useSetSaved } from './usePosts';

const POSTED_AT_FORMAT: Intl.DateTimeFormatOptions = { dateStyle: 'medium', timeStyle: 'short' };

export const postPath =(id: string) => `/community/posts/${id}`;

/** Who wrote a post or reply, and when. */
export function Byline({
  author,
  at,
  children,
}: Readonly<{ author: CommunityAuthor; at: string; children?: ReactNode }>) {
  return (
    <div className="community-byline">
      <MemberAvatar username={author.username} name={author.name} hasAvatar={author.hasAvatar} />
      <span className="community-list__who">
        <Link to={`/u/${author.username}`} className="community-list__name">
          {author.name}
        </Link>
        <span className="community-list__meta">
          @{author.username} ·{' '}
          <time dateTime={at}>
            {formatDateTime(at, activeLocale(), POSTED_AT_FORMAT)}
          </time>
          {children}
        </span>
      </span>
    </div>
  );
}

interface PostCardProps {
  readonly post: CommunityPost;
  /** On the post's own page the card does not link to itself. */
  readonly standalone?: boolean;
  readonly onDeleted?: () => void;
}

export function PostCard({ post, standalone = false, onDeleted }: PostCardProps) {
  const { t } = useTranslation();
  const [editing, setEditing] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const remove = useDeletePost(post.id);

  return (
    <article className="community-post" aria-label={t('community.post.by', { name: post.author.name })}>
      <Byline author={post.author} at={post.createdAt}>
        {post.editedAt && ` · ${t('community.post.edited')}`}
      </Byline>
      {editing ? (
        <EditForm post={post} onClose={() => setEditing(false)} />
      ) : (
        <p className="community-post__body">{post.body}</p>
      )}
      {post.images.length > 0 && (
        <ul className="community-images">
          {post.images.map((image, index) => (
            <li key={image.id}>
              <a href={image.url} target="_blank" rel="noopener noreferrer">
                <img
                  src={image.url}
                  width={image.width}
                  height={image.height}
                  loading="lazy"
                  alt={t('community.post.imageAlt', { n: index + 1, name: post.author.name })}
                />
              </a>
            </li>
          ))}
        </ul>
      )}
      {post.workflow && (
        <p className="community-post__workflow">
          <FlowArrow size={20} aria-hidden="true" />
          {post.workflow.id && post.workflow.name ? (
            <Link to={`/workflows/${post.workflow.id}`}>{post.workflow.name}</Link>
          ) : (
            <span>{t('community.post.workflowGone')}</span>
          )}
        </p>
      )}
      <PostActions post={post} standalone={standalone} />
      {post.own && !editing && (
        <div className="community-post__actions">
          <button
            type="button"
            className="cortex-btn cortex-btn--ghost"
            onClick={() => setEditing(true)}
          >
            {t('community.post.edit')}
          </button>
          <button
            type="button"
            className="cortex-btn cortex-btn--ghost"
            onClick={() => setDeleting(true)}
          >
            {t('community.post.delete')}
          </button>
        </div>
      )}
      <ConfirmDialog
        open={deleting}
        title={t('community.post.deleteTitle')}
        message={t('community.post.deleteMessage')}
        confirmLabel={t('community.post.delete')}
        busyLabel={t('community.post.deleting')}
        error={failureMessage(remove, t) ?? null}
        busy={remove.isPending}
        onCancel={() => {
          remove.reset();
          setDeleting(false);
        }}
        onConfirm={() => remove.mutate(undefined, { onSuccess: () => onDeleted?.() })}
      />
    </article>
  );
}

function PostActions({ post, standalone }: Readonly<{ post: CommunityPost; standalone: boolean }>) {
  const { t } = useTranslation();
  const like = useSetLiked(post.id);
  const save = useSetSaved(post.id);
  const [shared, setShared] = useState<'copied' | 'refused' | null>(null);
  const url = `${window.location.origin}${postPath(post.id)}`;
  const failed = like.isError ? like : save;
  const shown = (count: number) => formatNumber(count, activeLocale());
  const replies = t('community.post.replies', {
    count: post.replyCount,
    shown: shown(post.replyCount),
  });

  const share = async () => {
    try {
      await navigator.clipboard.writeText(url);
      setShared('copied');
    } catch {
      // No clipboard permission or an insecure origin: the address is shown to copy by hand.
      setShared('refused');
    }
  };

  return (
    <>
      <div className="community-post__actions">
        <button
          type="button"
          className="cortex-btn cortex-btn--ghost"
          aria-pressed={post.liked}
          aria-label={t('community.post.like')}
          disabled={like.isPending}
          onClick={() => like.mutate(!post.liked)}
        >
          <Heart size={20} weight={post.liked ? 'fill' : 'regular'} aria-hidden="true" />
          <span aria-hidden="true">{shown(post.likeCount)}</span>
        </button>
        <span className="visually-hidden">
          {t('community.post.likes', { count: post.likeCount, shown: shown(post.likeCount) })}
        </span>
        {standalone ? (
          <span className="community-list__meta">{replies}</span>
        ) : (
          <Link to={postPath(post.id)} className="cortex-btn cortex-btn--ghost">
            <ChatCircle size={20} aria-hidden="true" />
            {replies}
          </Link>
        )}
        <button
          type="button"
          className="cortex-btn cortex-btn--ghost"
          aria-pressed={post.saved}
          disabled={save.isPending}
          onClick={() => save.mutate(!post.saved)}
        >
          <BookmarkSimple size={20} weight={post.saved ? 'fill' : 'regular'} aria-hidden="true" />
          {t('community.post.save')}
        </button>
        <button type="button" className="cortex-btn cortex-btn--ghost" onClick={() => void share()}>
          <LinkSimple size={20} aria-hidden="true" />
          {t('community.post.share')}
        </button>
        {!post.own && <ReportContentButton postId={post.id} authorName={post.author.name} />}
      </div>
      {shared && (
        <p role="status" className="community-list__meta">
          {shared === 'copied' ? t('community.post.copied') : t('community.post.copyByHand', { url })}
        </p>
      )}
      {failed.isError && (
        <p role="alert" className="form-error">
          {failureMessage(failed, t)}{' '}
          {refusalCode(failed.error) === 'COMMUNITY_PROFILE_REQUIRED' && (
            <Link to="/profile">{t('community.page.settings')}</Link>
          )}
        </p>
      )}
    </>
  );
}

function EditForm({ post, onClose }: Readonly<{ post: CommunityPost; onClose: () => void }>) {
  const { t } = useTranslation();
  const edit = useEditPost(post.id);
  const [body, setBody] = useState(post.body);
  const id = useId();

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (!edit.isPending && body.trim() !== '') edit.mutate(body, { onSuccess: onClose });
  };

  return (
    <form onSubmit={submit} noValidate>
      <div className="field">
        <label htmlFor={id}>{t('community.post.editLabel')}</label>
        <textarea
          id={id}
          rows={4}
          maxLength={MAX_POST}
          value={body}
          autoFocus
          onChange={(event) => setBody(event.target.value)}
        />
      </div>
      {edit.isError && (
        <p role="alert" className="form-error">
          {failureMessage(edit, t)}
        </p>
      )}
      <div className="community-post__actions">
        <button
          type="submit"
          className="cortex-btn cortex-btn--primary"
          disabled={edit.isPending || body.trim() === ''}
          aria-busy={edit.isPending}
        >
          {t(edit.isPending ? 'community.post.savingEdit' : 'community.post.saveEdit')}
        </button>
        <button
          type="button"
          className="cortex-btn cortex-btn--ghost"
          disabled={edit.isPending}
          onClick={onClose}
        >
          {t('community.post.cancel')}
        </button>
      </div>
    </form>
  );
}
