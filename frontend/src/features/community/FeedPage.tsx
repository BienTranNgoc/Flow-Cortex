import type { CommunityPost } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { Link, useSearchParams } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { StatusBlock } from '../../app/StatusBlock';
import { PagedList } from './PagedList';
import { PostCard } from './PostCard';
import { PostComposer } from './PostComposer';
import { useOwnCommunityProfile } from './useCommunity';
import { FEED_SORTS, useFeed, type FeedSort } from './usePosts';
import './community.css';

const sortOf = (value: string | null): FeedSort =>
  FEED_SORTS.find((sort) => sort === value) ?? 'newest';

/** `/community` — what members the reader may see have posted. */
export function FeedPage() {
  const { t } = useTranslation();
  const [params] = useSearchParams();
  const sort = sortOf(params.get('sort'));

  return (
    <div className="community-page">
      <PageHeading title={t('community.feed.title')} lede={t('community.feed.lede')} />
      <Compose />
      <nav className="community-sections" aria-label={t('community.feed.sorts')}>
        {FEED_SORTS.map((option) => (
          <Link
            key={option}
            to={option === 'newest' ? '?' : `?sort=${option}`}
            replace
            className="community-sections__link"
            aria-current={option === sort ? 'page' : undefined}
          >
            {t(`community.feed.sort.${option}`)}
          </Link>
        ))}
      </nav>
      <Feed key={sort} sort={sort} />
    </div>
  );
}

/** Posting shows the member's name, so it needs their page on. */
function Compose() {
  const { t } = useTranslation();
  const own = useOwnCommunityProfile();
  if (own.isError && !own.data) {
    return (
      <StatusBlock
        kind="error"
        message={t('community.settings.loadFailed')}
        action={{ label: t('common.state.retry'), onClick: () => void own.refetch() }}
      />
    );
  }
  if (!own.data) return null;
  return own.data.enabled && own.data.username ? (
    <PostComposer username={own.data.username} />
  ) : (
    <StatusBlock
      kind="empty"
      message={t('community.feed.pageFirst')}
      action={{ label: t('community.page.settings'), to: '/profile' }}
    />
  );
}

function Feed({ sort }: Readonly<{ sort: FeedSort }>) {
  const { t } = useTranslation();
  const feed = useFeed(sort);
  return (
    <PagedList<CommunityPost>
      query={feed}
      label={t(`community.feed.sort.${sort}`)}
      empty={t(`community.feed.empty.${sort}`)}
      keyOf={(post) => post.id}
      render={(post) => <PostCard post={post} />}
    />
  );
}
