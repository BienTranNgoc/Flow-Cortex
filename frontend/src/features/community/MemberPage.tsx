import {
  ApiError,
  type CommunityBlock,
  type CommunityMember,
  type MemberProfileResponse,
  type MemberWorkflow,
} from '@flow-cortex/api-client';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useLocation, useParams, useSearchParams } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { formatDateTime, formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { failureMessage, useAuthToken } from '../auth/useAuth';
import { BlockDialog } from './BlockDialog';
import { MemberAvatar } from './MemberAvatar';
import { PagedList } from './PagedList';
import {
  refusalCode,
  useCommunityMember,
  useMemberList,
  useMemberWorkflows,
  useOwnCommunityProfile,
  useReloadCommunity,
  useSetFollowing,
  useUnblockMember,
  type MemberSide,
} from './useCommunity';
import './community.css';

type Section = 'workflows' | MemberSide;

function sectionOf(value: string | null): Section {
  return value === 'followers' || value === 'following' ? value : 'workflows';
}

/** `/u/:username` — a member's page, for signed-in members and, when its owner allows it, visitors. */
export function MemberPage() {
  const { username: address = '' } = useParams();
  const username = address.toLowerCase();
  // A new address is a new page: its dialogs, block notice and failed follow do not carry over.
  return <MemberPageOf key={username} username={username} />;
}

function MemberPageOf({ username }: Readonly<{ username: string }>) {
  const { t } = useTranslation();
  const member = useCommunityMember(username);
  const [blocked, setBlocked] = useState<CommunityBlock | null>(null);

  if (blocked) return <BlockedNotice block={blocked} onUnblocked={() => setBlocked(null)} />;
  if (member.isPending) {
    return (
      <BusyRegion label={t('community.page.loading')}>
        <Skeleton shape="row" count={3} />
      </BusyRegion>
    );
  }
  if (member.data && !isGone(member.error)) {
    return <MemberProfile member={member.data} onBlocked={setBlocked} />;
  }
  return isGone(member.error) ? (
    <MissingMember username={username} />
  ) : (
    <>
      <PageHeading title={`@${username}`} />
      <StatusBlock
        kind="error"
        message={failureMessage(member, t, 'community.page.failed') ?? t('community.page.failed')}
        action={{ label: t('common.state.retry'), onClick: () => void member.refetch() }}
      />
    </>
  );
}

const isGone = (error: unknown) => error instanceof ApiError && error.status === 404;

/** Only the owner is told why: for anyone else a closed page and an unknown name are the same. */
function MissingMember({ username }: Readonly<{ username: string }>) {
  const { t } = useTranslation();
  const own = useOwnCommunityProfile();
  const mine = own.data?.username === username;
  return (
    <>
      <PageHeading title={t(mine ? 'community.page.offTitle' : 'community.page.missingTitle')} />
      <StatusBlock
        kind="empty"
        message={t(mine ? 'community.page.off' : 'community.page.missing')}
        action={
          mine
            ? { label: t('community.page.settings'), to: '/profile' }
            : { label: t('community.page.home'), to: '/' }
        }
      />
    </>
  );
}

function BlockedNotice({
  block,
  onUnblocked,
}: Readonly<{ block: CommunityBlock; onUnblocked: () => void }>) {
  const { t } = useTranslation();
  const unblock = useUnblockMember();
  const reload = useReloadCommunity();
  return (
    <>
      <PageHeading title={t('community.block.doneTitle', { name: block.name })} />
      <p role="status">{t('community.block.done')}</p>
      <button
        type="button"
        className="cortex-btn cortex-btn--secondary"
        disabled={unblock.isPending}
        onClick={() =>
          unblock.mutate(block.id, {
            onSuccess: () => {
              void reload();
              onUnblocked();
            },
          })
        }
      >
        {t('community.block.undo')}
      </button>
      {unblock.isError && (
        <p role="alert" className="form-error">
          {failureMessage(unblock, t)}
        </p>
      )}
    </>
  );
}

function MemberProfile({
  member,
  onBlocked,
}: Readonly<{ member: MemberProfileResponse; onBlocked: (block: CommunityBlock) => void }>) {
  const { t } = useTranslation();
  const [params] = useSearchParams();
  const asked = sectionOf(params.get('list'));
  const section = member.listsOpen ? asked : 'workflows';
  const joined = formatDateTime(`${member.joinedMonth}-01T00:00:00Z`, activeLocale(), {
    month: 'long',
    year: 'numeric',
    timeZone: 'UTC',
  });

  return (
    <div className="community-page">
      <header className="community-profile">
        <MemberAvatar
          username={member.username}
          name={member.name}
          hasAvatar={member.hasAvatar}
          large
        />
        <div className="community-profile__text">
          <PageHeading
            title={member.name}
            lede={
              <>
                @{member.username} · {t('community.page.joined', { month: joined })}
                {member.followsYou && (
                  <span className="community-profile__tag">{t('community.page.followsYou')}</span>
                )}
              </>
            }
          />
          {member.bio && <p className="community-profile__bio">{member.bio}</p>}
          <MemberActions member={member} onBlocked={onBlocked} />
        </div>
      </header>

      <nav className="community-sections" aria-label={t('community.page.sections')}>
        <SectionLink section="workflows" current={section} count={member.workflowCount} open />
        <SectionLink
          section="followers"
          current={section}
          count={member.followerCount}
          open={member.listsOpen}
        />
        <SectionLink
          section="following"
          current={section}
          count={member.followingCount}
          open={member.listsOpen}
        />
      </nav>

      {section === 'workflows' ? (
        <MemberWorkflows username={member.username} />
      ) : (
        <MemberList key={section} username={member.username} side={section} own={member.self} />
      )}
    </div>
  );
}

/** A count the member hides is left out; one whose list is closed is text instead of a link. */
function SectionLink({
  section,
  current,
  count,
  open,
}: Readonly<{
  section: Section;
  current: Section;
  count?: number | null | undefined;
  open: boolean;
}>) {
  const { t } = useTranslation();
  const counted = count !== undefined && count !== null;
  if (!open && !counted) return null;
  const label = counted
    ? t(`community.section.${section}.counted`, {
        count,
        shown: formatNumber(count, activeLocale()),
      })
    : t(`community.section.${section}.label`);
  if (!open) return <span className="community-sections__fact">{label}</span>;
  return (
    <Link
      to={section === 'workflows' ? '?' : `?list=${section}`}
      replace
      className="community-sections__link"
      aria-current={section === current ? 'page' : undefined}
    >
      {label}
    </Link>
  );
}

function MemberActions({
  member,
  onBlocked,
}: Readonly<{ member: MemberProfileResponse; onBlocked: (block: CommunityBlock) => void }>) {
  const { t } = useTranslation();
  const signedIn = useAuthToken() !== null;
  const { pathname, search } = useLocation();
  const follow = useSetFollowing(member.username);
  const reload = useReloadCommunity();
  const [blocking, setBlocking] = useState(false);

  if (member.self) {
    return (
      <Link to="/profile" className="action-link">
        {t('community.page.settings')}
      </Link>
    );
  }
  if (!signedIn) {
    return (
      <Link
        to="/login"
        state={{ from: pathname + search }}
        className="cortex-btn cortex-btn--primary"
      >
        {t('community.page.signInToFollow')}
      </Link>
    );
  }
  return (
    <>
      <div className="community-profile__actions">
        <button
          type="button"
          className={`cortex-btn cortex-btn--${member.following ? 'secondary' : 'primary'}`}
          disabled={follow.isPending}
          aria-busy={follow.isPending}
          onClick={() => follow.mutate(!member.following)}
        >
          {t(member.following ? 'community.page.unfollow' : 'community.page.follow')}
        </button>
        <button
          type="button"
          className="cortex-btn cortex-btn--ghost"
          onClick={() => setBlocking(true)}
        >
          {t('community.block.action')}
        </button>
      </div>
      {follow.isError && (
        <p role="alert" className="form-error">
          {failureMessage(follow, t)}{' '}
          {refusalCode(follow.error) === 'COMMUNITY_PROFILE_REQUIRED' && (
            <Link to="/profile">{t('community.page.settings')}</Link>
          )}
        </p>
      )}
      <BlockDialog
        member={blocking ? member : null}
        onClose={() => setBlocking(false)}
        onBlocked={(block) => {
          onBlocked(block);
          void reload();
        }}
      />
    </>
  );
}

function MemberWorkflows({ username }: Readonly<{ username: string }>) {
  const { t } = useTranslation();
  const workflows = useMemberWorkflows(username);
  return (
    <PagedList<MemberWorkflow>
      query={workflows}
      label={t('community.section.workflows.label')}
      empty={t('community.section.workflows.empty')}
      keyOf={(workflow) => workflow.id}
      render={(workflow) => (
        <>
          <Link to={`/workflows/${workflow.id}`} className="community-list__name">
            {workflow.name}
          </Link>
          <span className="community-list__meta">
            {formatDateTime(workflow.publishedAt, activeLocale(), { dateStyle: 'medium' })}
          </span>
        </>
      )}
    />
  );
}

function MemberList({
  username,
  side,
  own,
}: Readonly<{ username: string; side: MemberSide; own: boolean }>) {
  const { t } = useTranslation();
  const members = useMemberList(username, side);
  const reload = useReloadCommunity();
  const [blocking, setBlocking] = useState<CommunityMember | null>(null);
  return (
    <>
      <PagedList<CommunityMember>
        query={members}
        label={t(`community.section.${side}.label`)}
        empty={t(`community.section.${side}.empty`)}
        keyOf={(member) => member.username}
        render={(member) => (
          <>
            <MemberAvatar
              username={member.username}
              name={member.name}
              hasAvatar={member.hasAvatar}
            />
            <span className="community-list__who">
              {member.open ? (
                <Link to={`/u/${member.username}`} className="community-list__name">
                  {member.name}
                </Link>
              ) : (
                <span className="community-list__name">{member.name}</span>
              )}
              <span className="community-list__meta">
                @{member.username}
                {member.self && ` · ${t('community.list.you')}`}
                {member.following && ` · ${t('community.list.following')}`}
              </span>
            </span>
            {own && side === 'followers' && (
              <button
                type="button"
                className="cortex-btn cortex-btn--ghost"
                aria-label={t('community.block.title', { name: member.name })}
                onClick={() => setBlocking(member)}
              >
                {t('community.block.action')}
              </button>
            )}
          </>
        )}
      />
      <BlockDialog
        member={blocking}
        onClose={() => setBlocking(null)}
        onBlocked={() => void reload()}
      />
    </>
  );
}
