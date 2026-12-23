import { ApiError, type CommunityReply } from '@flow-cortex/api-client';
import { useId, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { failureMessage } from '../auth/useAuth';
import { ConfirmDialog } from '../drive/shared/ConfirmDialog';
import { PagedList } from './PagedList';
import { Byline, PostCard } from './PostCard';
import { ReportContentButton } from './ReportContentButton';
import { refusalCode } from './useCommunity';
import { useAddReply, useDeleteReply, usePost, useReplies } from './usePosts';
import './community.css';

const MAX_REPLY = 1000;

/** `/community/posts/:postId` — one post with its replies; the address the share button copies. */
export function PostPage() {
  const { postId = '' } = useParams();
  return <PostPageOf key={postId} postId={postId} />;
}

function PostPageOf({ postId }: Readonly<{ postId: string }>) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const post = usePost(postId);
  // An address that is not a post id is refused as a bad request; to a reader both mean "no such post".
  const gone =
    post.error instanceof ApiError && (post.error.status === 404 || post.error.status === 400);

  if (post.isPending) {
    return (
      <BusyRegion label={t('community.post.loading')}>
        <Skeleton shape="row" count={3} />
      </BusyRegion>
    );
  }
  if (gone || !post.data) {
    return (
      <>
        <PageHeading title={t(gone ? 'community.post.missingTitle' : 'community.post.title')} />
        <StatusBlock
          kind={gone ? 'empty' : 'error'}
          message={t(gone ? 'community.post.missing' : 'community.post.failed')}
          action={
            gone
              ? { label: t('community.post.toFeed'), to: '/community' }
              : { label: t('common.state.retry'), onClick: () => void post.refetch() }
          }
        />
      </>
    );
  }
  return (
    <div className="community-page">
      <PageHeading title={t('community.post.by', { name: post.data.author.name })} />
      <Link to="/community" className="action-link">
        {t('community.post.toFeed')}
      </Link>
      <PostCard post={post.data} standalone onDeleted={() => navigate('/community')} />
      <section aria-labelledby="community-replies-title">
        <h2 id="community-replies-title" className="community-settings__subtitle">
          {t('community.reply.title')}
        </h2>
        <ReplyForm postId={postId} />
        <Replies postId={postId} />
      </section>
    </div>
  );
}

function ReplyForm({ postId }: Readonly<{ postId: string }>) {
  const { t } = useTranslation();
  const add = useAddReply(postId);
  const [body, setBody] = useState('');
  const id = useId();

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (!add.isPending && body.trim() !== '') add.mutate(body, { onSuccess: () => setBody('') });
  };

  return (
    <form className="community-compose" onSubmit={submit} noValidate>
      <div className="field">
        <label htmlFor={id}>{t('community.reply.body')}</label>
        <textarea
          id={id}
          rows={2}
          maxLength={MAX_REPLY}
          value={body}
          onChange={(event) => setBody(event.target.value)}
        />
      </div>
      {add.isError && (
        <p role="alert" className="form-error">
          {failureMessage(add, t)}{' '}
          {refusalCode(add.error) === 'COMMUNITY_PROFILE_REQUIRED' && (
            <Link to="/profile">{t('community.page.settings')}</Link>
          )}
        </p>
      )}
      {add.isSuccess && body === '' && <p role="status">{t('community.reply.sent')}</p>}
      <button
        type="submit"
        className="cortex-btn cortex-btn--primary"
        disabled={add.isPending || body.trim() === ''}
        aria-busy={add.isPending}
      >
        {t(add.isPending ? 'community.reply.sending' : 'community.reply.send')}
      </button>
    </form>
  );
}

function Replies({ postId }: Readonly<{ postId: string }>) {
  const { t } = useTranslation();
  const replies = useReplies(postId);
  const remove = useDeleteReply(postId);
  const [deleting, setDeleting] = useState<CommunityReply | null>(null);
  return (
    <>
      <PagedList<CommunityReply>
        query={replies}
        label={t('community.reply.title')}
        empty={t('community.reply.empty')}
        keyOf={(reply) => reply.id}
        render={(reply) => (
          <div className="community-post">
            <Byline author={reply.author} at={reply.createdAt} />
            <p className="community-post__body">{reply.body}</p>
            <div className="community-post__actions">
              {reply.own ? (
                <button
                  type="button"
                  className="cortex-btn cortex-btn--ghost"
                  onClick={() => setDeleting(reply)}
                >
                  {t('community.reply.delete')}
                </button>
              ) : (
                <ReportContentButton
                  postId={postId}
                  replyId={reply.id}
                  authorName={reply.author.name}
                />
              )}
            </div>
          </div>
        )}
      />
      <ConfirmDialog
        open={deleting !== null}
        title={t('community.reply.deleteTitle')}
        message={t('community.reply.deleteMessage')}
        confirmLabel={t('community.reply.delete')}
        busyLabel={t('community.post.deleting')}
        error={failureMessage(remove, t) ?? null}
        busy={remove.isPending}
        onCancel={() => {
          remove.reset();
          setDeleting(null);
        }}
        onConfirm={() => {
          if (deleting) remove.mutate(deleting.id, { onSuccess: () => setDeleting(null) });
        }}
      />
    </>
  );
}
