import type { CommunityBlock, OwnCommunityProfile } from '@flow-cortex/api-client';
import { useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { failureMessage } from '../auth/useAuth';
import { PagedList } from './PagedList';
import {
  useBlockedMembers,
  useOwnCommunityProfile,
  useReloadCommunity,
  useSaveOwnCommunityProfile,
  useUnblockMember,
} from './useCommunity';
import './community.css';

const MAX_BIO = 300;

/** The member's own page: whether it is on, who may read it signed out, the bio, and who is blocked. */
export function CommunitySettings({ username }: Readonly<{ username: string | undefined }>) {
  const { t } = useTranslation();
  const own = useOwnCommunityProfile();

  return (
    <section aria-labelledby="community-settings-title" className="community-settings">
      <h2 id="community-settings-title" className="profile-card__title">
        {t('community.settings.title')}
      </h2>
      <p className="profile-card__hint">{t('community.settings.hint')}</p>
      {own.isPending && (
        <BusyRegion label={t('community.list.loading')}>
          <Skeleton shape="row" count={2} />
        </BusyRegion>
      )}
      {own.isError && !own.data && (
        <StatusBlock
          kind="error"
          message={t('community.settings.loadFailed')}
          action={{ label: t('common.state.retry'), onClick: () => void own.refetch() }}
        />
      )}
      {own.data && <SettingsForm saved={own.data} username={username} />}
      <h3 className="community-settings__subtitle">{t('community.settings.blockedTitle')}</h3>
      <BlockedMembers />
    </section>
  );
}

function SettingsForm({
  saved,
  username,
}: Readonly<{ saved: OwnCommunityProfile; username: string | undefined }>) {
  const { t } = useTranslation();
  const save = useSaveOwnCommunityProfile();
  const [enabled, setEnabled] = useState(saved.enabled);
  const [openToVisitors, setOpenToVisitors] = useState(saved.openToVisitors);
  const [bio, setBio] = useState(saved.bio);

  const onSubmit = (event: FormEvent) => {
    event.preventDefault();
    save.mutate({ enabled, openToVisitors, bio });
  };

  return (
    <form onSubmit={onSubmit} noValidate>
      <label className="community-settings__choice">
        <input
          type="checkbox"
          checked={enabled}
          disabled={!username && !enabled}
          aria-describedby="community-enabled-hint"
          onChange={(event) => setEnabled(event.target.checked)}
        />
        <span>{t('community.settings.enabled')}</span>
      </label>
      <p id="community-enabled-hint" className="profile-card__hint">
        {username
          ? t('community.settings.address', { address: `/u/${username}` })
          : t('community.settings.usernameFirst')}
      </p>
      <label className="community-settings__choice">
        <input
          type="checkbox"
          checked={openToVisitors}
          disabled={!enabled}
          aria-describedby="community-visitors-hint"
          onChange={(event) => setOpenToVisitors(event.target.checked)}
        />
        <span>{t('community.settings.visitors')}</span>
      </label>
      <p id="community-visitors-hint" className="profile-card__hint">
        {t('community.settings.visitorsHint')}
      </p>
      <div className="field">
        <label htmlFor="community-bio">{t('community.settings.bio')}</label>
        <textarea
          id="community-bio"
          rows={3}
          maxLength={MAX_BIO}
          value={bio}
          aria-describedby="community-bio-hint"
          onChange={(event) => setBio(event.target.value)}
        />
        <p id="community-bio-hint" className="profile-card__hint">
          {t('community.settings.bioHint', { max: MAX_BIO })}
        </p>
      </div>
      {save.isError && (
        <p role="alert" className="form-error">
          {failureMessage(save, t)}
        </p>
      )}
      {save.isSuccess && (
        <p role="status" className="profile-saved">
          {t('community.settings.saved')}
        </p>
      )}
      <div className="community-settings__actions">
        <button type="submit" className="cortex-btn cortex-btn--primary" disabled={save.isPending}>
          {t(save.isPending ? 'community.settings.saving' : 'community.settings.save')}
        </button>
        {saved.enabled && username && (
          <Link to={`/u/${username}`} className="action-link">
            {t('community.settings.view')}
          </Link>
        )}
      </div>
    </form>
  );
}

function BlockedMembers() {
  const { t } = useTranslation();
  const blocks = useBlockedMembers();
  const unblock = useUnblockMember();
  const reload = useReloadCommunity();
  return (
    <>
      <PagedList<CommunityBlock>
        query={blocks}
        label={t('community.settings.blockedTitle')}
        empty={t('community.settings.blockedEmpty')}
        keyOf={(block) => block.id}
        render={(block) => (
          <>
            <span className="community-list__who">
              <span className="community-list__name">{block.name}</span>
              <span className="community-list__meta">@{block.username}</span>
            </span>
            <button
              type="button"
              className="cortex-btn cortex-btn--ghost"
              disabled={unblock.isPending}
              aria-label={t('community.block.unblockName', { name: block.name })}
              onClick={() => unblock.mutate(block.id, { onSettled: () => void reload() })}
            >
              {t('community.block.unblock')}
            </button>
          </>
        )}
      />
      {unblock.isError && (
        <p role="alert" className="form-error">
          {failureMessage(unblock, t)}
        </p>
      )}
    </>
  );
}
