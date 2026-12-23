import { zodResolver } from '@hookform/resolvers/zod';
import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { accountStatsEnabled } from '../../app/featureFlags';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { useFeatures } from '../../app/useFeatures';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { CommunitySettings } from '../community/CommunitySettings';
import { BillingBanner } from '../credits/BillingBanner';
import { useBalance } from '../credits/useBalance';
import { AccountDeletionZone } from './AccountDeletionZone';
import { ApiTokensSection } from './ApiTokensSection';
import { AvatarPickerDialog } from '../profile/AvatarPickerDialog';
import { CoverPickerDialog } from '../profile/CoverPickerDialog';
import { useImageFailure } from '../profile/useImageFailure';
import { useProfileImagesQuery } from '../profile/useProfileImages';
import { roleLabel, statusLabel } from './enumLabels';
import { PhoneVerification } from './PhoneVerification';
import { PrivacySection } from './PrivacySection';
import { profileSchema, type ProfileFormValues } from './profileSchema';
import { TwoFactorSection } from './TwoFactorSection';
import { UsernameField } from './UsernameField';
import { failureMessage, useMeQuery } from './useAuth';
import { useOwnProfileQuery, useUpdateNames } from './useOwnProfile';
import { useTotpStatusQuery } from './useTotp';
import './ProfilePage.css';

const NAME_FIELDS = [
  { name: 'name', id: 'profile-name', label: 'nameLabel', placeholder: 'namePlaceholder' },
  {
    name: 'lastName',
    id: 'profile-last-name',
    label: 'lastNameLabel',
    placeholder: 'lastNamePlaceholder',
  },
  {
    name: 'firstName',
    id: 'profile-first-name',
    label: 'firstNameLabel',
    placeholder: 'firstNamePlaceholder',
  },
] as const;

/** Row placeholders in a busy region while the profile reads load. */
function ProfileLoading() {
  const { t } = useTranslation();
  return (
    <BusyRegion label={t('auth.profile.loading')}>
      <Skeleton shape="row" count={3} />
    </BusyRegion>
  );
}

function savedNames(
  displayName: string | null | undefined,
  own: { name?: string; firstName?: string; lastName?: string } | undefined,
): ProfileFormValues {
  return {
    name: own?.name ?? displayName ?? '',
    firstName: own?.firstName ?? '',
    lastName: own?.lastName ?? '',
  };
}

function initialsFrom(name: string | null | undefined, email: string | null | undefined): string {
  const source = (name ?? '').trim() || email || '';
  const parts = source.split(/[\s@.]+/).filter(Boolean);
  if (parts.length === 0) return '?';
  if (parts.length === 1) return parts[0]!.slice(0, 2).toUpperCase();
  return (parts[0]![0]! + parts[1]![0]!).toUpperCase();
}

function ProfileTwoFactorFact({ status }: Readonly<{ status: ReturnType<typeof useTotpStatusQuery> }>) {
  const { t } = useTranslation();
  const data = status.isError ? undefined : status.data;
  let label = t('auth.profile.twoFactorUnavailable');
  if (data) {
    label = data.enabled ? t('auth.profile.twoFactorEnabled') : t('auth.profile.twoFactorDisabled');
  } else if (status.isPending) {
    label = t('auth.profile.loading');
  }

  return (
    <div>
      <dt>{t('auth.profile.twoFactorLabel')}</dt>
      <dd>
        <span className={data?.enabled ? 'profile-fact-badge' : undefined}>{label}</span>
      </dd>
    </div>
  );
}

/** My own names, username and privacy; email/role/status are not self-service. */
export function ProfilePage() {
  const { t } = useTranslation();
  const meQuery = useMeQuery();
  const ownProfile = useOwnProfileQuery();
  const totpStatus = useTotpStatusQuery();
  const { phoneVerification, personalAccessTokens, community } = useFeatures();
  const credits = useBalance();
  const images = useProfileImagesQuery();
  const avatar = useImageFailure(images.data?.avatar?.url);
  const cover = useImageFailure(images.data?.cover?.url);
  const [picker, setPicker] = useState<'avatar' | 'cover' | null>(null);
  const {
    register,
    handleSubmit,
    formState: { errors },
    reset,
  } = useForm<ProfileFormValues>({
    resolver: zodResolver(profileSchema),
    ...(meQuery.data && ownProfile.data
      ? { values: savedNames(meQuery.data.name, ownProfile.data) }
      : {}),
  });

  const updateMutation = useUpdateNames();

  if (meQuery.isLoading) {
    return (
      <div className="profile-page">
        <ProfileLoading />
      </div>
    );
  }
  if (meQuery.isError) {
    return (
      <div className="profile-page">
        <PageHeading title={t('auth.profile.title')} />
        <p role="alert" className="form-error">
          {t('auth.profile.loadError')}{' '}
          <button type="button" onClick={() => void meQuery.refetch()}>
            {t('auth.profile.retry')}
          </button>
        </p>
      </div>
    );
  }
  if (!meQuery.data) {
    return (
      <div className="profile-page">
        <ProfileLoading />
      </div>
    );
  }

  const me = meQuery.data;
  const showAccountStats = accountStatsEnabled();
  const initials = initialsFrom(me.name, me.email);
  const onSubmit = handleSubmit((values) => updateMutation.mutate(values));
  const onCancel = () => reset(savedNames(me.name, ownProfile.data));
  const ownProfileError = ownProfile.isError && (
    <p role="alert" className="form-error">
      {t('auth.profile.loadError')}{' '}
      <button type="button" onClick={() => void ownProfile.refetch()}>
        {t('auth.profile.retry')}
      </button>
    </p>
  );
  const serverError = failureMessage(updateMutation, t);
  const username = ownProfile.data?.username;

  return (
    <div className="profile-page">
      <PageHeading title={t('auth.profile.headline')} lede={t('auth.profile.subtitle')} />

      <BillingBanner />

      <div className="profile-grid">
        {/* Left card — identity */}
        <aside
          className="profile-card profile-card--identity"
          aria-label={t('auth.profile.summaryLabel')}
        >
          <div className="profile-cover" aria-hidden="true">
            {cover.shown ? (
              <img src={images.data?.cover?.url} alt="" onError={cover.onError} />
            ) : (
              <span>{t('auth.profile.images.coverPlaceholder')}</span>
            )}
          </div>

          <div className="profile-avatar" aria-hidden="true">
            {avatar.shown ? (
              <img src={images.data?.avatar?.url} alt="" onError={avatar.onError} />
            ) : (
              <span>{initials}</span>
            )}
          </div>

          <div className="profile-image-actions">
            <button
              type="button"
              className="cortex-btn cortex-btn--ghost"
              onClick={() => setPicker('avatar')}
            >
              {t('auth.profile.images.changePhoto')}
            </button>
            <button
              type="button"
              className="cortex-btn cortex-btn--ghost"
              onClick={() => setPicker('cover')}
            >
              {t('auth.profile.images.changeCover')}
            </button>
          </div>

          <div className="profile-identity__text">
            <h2>{me.name?.trim() || t('auth.profile.unnamed')}</h2>
            <p className="profile-identity__email">{me.email}</p>
            <span className="profile-role-pill">{roleLabel(t, me.role, me.roleName)}</span>
          </div>

          {credits !== undefined && (
            <dl className="profile-balance">
              <dt>{t('auth.profile.creditBalance')}</dt>
              <dd>{formatNumber(credits.balance, activeLocale())}</dd>
            </dl>
          )}
          <dl className="profile-facts">
            <div>
              <dt>{t('auth.profile.usernameLabel')}</dt>
              <dd>{username ? `@${username}` : '—'}</dd>
            </div>
            <div>
              <dt>{t('auth.profile.statusLabel')}</dt>
              <dd>
                <span className={me.status === 'ACTIVE' ? 'profile-fact-badge' : undefined}>
                  {statusLabel(t, me.status) || '—'}
                </span>
              </dd>
            </div>
            <ProfileTwoFactorFact status={totpStatus} />
          </dl>
          {showAccountStats && (
            <ul className="profile-stats" aria-label={t('auth.profile.statsLabel')}>
              <li>
                <span className="profile-stats__value">{formatNumber(1248, activeLocale())}</span>
                <span className="profile-stats__label">{t('auth.profile.stats.xp')}</span>
              </li>
              <li>
                <span className="profile-stats__value">
                  {t('auth.profile.stats.streakValue', { days: 14 })}
                </span>
                <span className="profile-stats__label">{t('auth.profile.stats.streak')}</span>
              </li>
              <li>
                <span className="profile-stats__value">#42</span>
                <span className="profile-stats__label">{t('auth.profile.stats.rank')}</span>
              </li>
            </ul>
          )}
        </aside>

        {/* Right card — edit form + identity facts */}
        <section
          className="profile-card profile-card--form"
          aria-label={t('auth.profile.editLabel')}
        >
          <h2 className="profile-card__title">{t('auth.profile.editTitle')}</h2>

          {!ownProfile.data && (ownProfileError || <ProfileLoading />)}
          {ownProfile.data && (
            <form onSubmit={onSubmit} noValidate>
              <div className="profile-name-fields">
                {NAME_FIELDS.map(({ name, id, label, placeholder }) => (
                  <div className="field" key={name}>
                    <label htmlFor={id}>{t(`auth.profile.${label}`)}</label>
                    <input
                      id={id}
                      {...register(name)}
                      aria-invalid={Boolean(errors[name]) || undefined}
                      placeholder={t(`auth.profile.${placeholder}`)}
                    />
                    {errors[name]?.message && (
                      <p role="alert" className="form-error">
                        {t(errors[name].message)}
                      </p>
                    )}
                  </div>
                ))}
              </div>

              {serverError && (
                <p role="alert" className="form-error">
                  {serverError}
                </p>
              )}
              {updateMutation.isSuccess && (
                <output className="profile-saved">
                  {t('auth.profile.saved')}
                </output>
              )}

              <div className="profile-form__actions">
                <button
                  type="button"
                  className="cortex-btn cortex-btn--ghost"
                  onClick={onCancel}
                  disabled={updateMutation.isPending}
                >
                  {t('auth.profile.cancel')}
                </button>
                <button
                  type="submit"
                  className="cortex-btn cortex-btn--primary"
                  disabled={updateMutation.isPending}
                >
                  {updateMutation.isPending ? t('auth.profile.saving') : t('auth.profile.save')}
                </button>
              </div>
            </form>
          )}

          {ownProfile.data && (
            <>
              <hr className="profile-card__divider" />
              <UsernameField
                username={ownProfile.data.username}
                nextChangeAt={ownProfile.data.usernameNextChangeAt}
              />
            </>
          )}

          <hr className="profile-card__divider" />

          {community && (
            <>
              <CommunitySettings username={ownProfile.data?.username} />
              <hr className="profile-card__divider" />
            </>
          )}

          <PrivacySection />

          {phoneVerification && (
            <>
              <hr className="profile-card__divider" />
              <PhoneVerification />
            </>
          )}

          <hr className="profile-card__divider" />
          <TwoFactorSection status={totpStatus} />

          {personalAccessTokens && me.role === 'ADMIN' && (
            <>
              <hr className="profile-card__divider" />
              <ApiTokensSection />
            </>
          )}

          <AccountDeletionZone />
        </section>
      </div>

      <AvatarPickerDialog open={picker === 'avatar'} onClose={() => setPicker(null)} />
      <CoverPickerDialog open={picker === 'cover'} onClose={() => setPicker(null)} />
    </div>
  );
}
