import { ApiError } from '@flow-cortex/api-client';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useParams } from 'react-router-dom';
import { z } from 'zod';
import { ArrowLeft } from '@phosphor-icons/react';
import { PageHeading } from '../../app/PageHeading';
import { StatusPill } from '../../app/StatusPill';
import { Timestamp } from '../../app/AdminList';
import { usePageTitle } from '../../app/usePageTitle';
import { can } from '../../app/permissions';
import { useMeQuery } from '../auth/useAuth';
import {
  roleLabel,
  signInMethodLabel,
  stateLabel,
  stateTone,
  statusLabel,
} from './enumLabels';
import { RoleOptions } from './RoleOptions';
import { ConfirmDialog } from '../content/EditorDialogs';
import { canManageAccount, canResetTotp } from './userAccess';
import { UserActivitySection } from './UserActivitySection';
import { roleCodeSchema } from './userSchemas';
import { useAssignableRoles } from './useAssignableRoles';
import {
  useResetTotpMutation,
  useRevealIdentity,
  useUpdateUserMutation,
  useUserQuery,
} from './useUsers';
import './userDetail.css';

const userIdSchema = z.string().uuid();

/** 503 is the audit trail refusing to record the reveal; any other failure gets the generic message. */
function revealErrorKey(error: unknown): string {
  return error instanceof ApiError && error.status === 503
    ? 'users.detail.revealUnavailable'
    : 'users.detail.revealError';
}

export function UserDetailPage() {
  const { t } = useTranslation();
  usePageTitle(t('users.detail.title'));
  const me = useMeQuery().data;
  const { assignable, names } = useAssignableRoles();
  const { userId = '' } = useParams();
  const parsedId = userIdSchema.safeParse(userId);
  const userQuery = useUserQuery(parsedId.success ? parsedId.data : '');
  const updateMutation = useUpdateUserMutation();
  const resetTotpMutation = useResetTotpMutation();
  const [confirmingTotpReset, setConfirmingTotpReset] = useState(false);
  const revealMutation = useRevealIdentity(parsedId.success ? parsedId.data : '');
  const [role, setRole] = useState('');
  const [roleErrorKey, setRoleErrorKey] = useState('');

  if (!parsedId.success) {
    return (
      <div>
        <h1>{t('users.detail.notFound')}</h1>
        <p className="cortex-admin-error" role="alert">
          {t('users.detail.invalidId')}
        </p>
        <Link className="cortex-admin-link" to="/users">
          {t('users.detail.backToUsers')}
        </Link>
      </div>
    );
  }

  if (userQuery.isLoading) {
    return (
      <div>
        <h1>{t('users.detail.title')}</h1>
        <output className="cortex-admin-loading">{t('users.detail.loading')}</output>
      </div>
    );
  }

  if (userQuery.isError || !userQuery.data) {
    return (
      <div>
        <h1>{t('users.detail.title')}</h1>
        <div className="cortex-admin-error">
          <p role="alert">{t('users.detail.loadError')}</p>
          <button type="button" className="cortex-admin-btn" onClick={() => userQuery.refetch()}>
            {t('users.detail.retry')}
          </button>
          <Link className="cortex-admin-link" to="/users">
            {t('users.detail.backToUsers')}
          </Link>
        </div>
      </div>
    );
  }

  const user = userQuery.data;
  const manageable = canManageAccount(me, user);
  const canReveal = can(me, 'user.account.view_pii');
  const updateError =
    updateMutation.error instanceof ApiError ? updateMutation.error.problem : undefined;
  const totpResettable = canResetTotp(me, user);
  const totpResetError = resetTotpMutation.error
    ? ((resetTotpMutation.error instanceof ApiError
        ? resetTotpMutation.error.problem?.detail
        : undefined) ?? t('common.errors.requestFailed'))
    : undefined;
  const resetTotp = () =>
    resetTotpMutation.mutate(parsedId.data, { onSuccess: () => setConfirmingTotpReset(false) });
  const nextStatus = user.status === 'SUSPENDED' ? 'ACTIVE' : 'SUSPENDED';
  const revealed = revealMutation.data?.id === user.id ? revealMutation.data : undefined;
  const email = revealed?.email ?? user.email;
  const name = revealed?.name ?? user.name;
  const initials = name?.trim().charAt(0).toUpperCase() || '?';
  const saveRole = () => {
    const parsedRole = roleCodeSchema.safeParse(role || user.role || 'MEMBER');
    if (!parsedRole.success) {
      setRoleErrorKey('users.detail.invalidRole');
      return;
    }
    setRoleErrorKey('');
    updateMutation.mutate({ id: parsedId.data, changes: { role: parsedRole.data } });
  };

  return (
    <div>
      <Link className="cortex-admin-back-link" to="/users">
        <ArrowLeft size={16} aria-hidden="true" /> {t('users.detail.allUsers')}
      </Link>
      <PageHeading
        eyebrow={t('users.detail.eyebrow')}
        title={name || email || t('users.detail.userFallback')}
        description={email}
        actions={
          <>
            <Link className="cortex-admin-link" to={`/credits/${parsedId.data}`}>
              {t('users.detail.openCredits')}
            </Link>
            {user.state && (
              <StatusPill tone={stateTone(user.state)} label={stateLabel(t, user.state)} />
            )}
          </>
        }
      />

      <div className="cortex-admin-detail-grid">
        <section className="cortex-admin-panel">
          <header className="cortex-admin-section-heading">
            <div>
              <h2>{t('users.detail.accountInfo')}</h2>
              <p>{t('users.detail.accountInfoHint')}</p>
            </div>
          </header>
          <div className="cortex-admin-user-cell">
            <span
              className="cortex-admin-user-avatar cortex-admin-user-avatar--lg"
              aria-hidden="true"
            >
              {initials}
            </span>
            <div>
              <strong>{name || '—'}</strong>
              <p className="cortex-admin-page-description">{email}</p>
            </div>
          </div>
          {canReveal && (
            <div className="cortex-admin-reveal">
              {revealed ? (
                <p className="cortex-admin-stale">{t('users.detail.revealed')}</p>
              ) : (
                <button
                  type="button"
                  className="cortex-admin-btn cortex-admin-btn--sm"
                  onClick={() => revealMutation.mutate()}
                  disabled={revealMutation.isPending}
                >
                  {revealMutation.isPending
                    ? t('users.detail.revealing')
                    : t('users.detail.reveal')}
                </button>
              )}
              {revealMutation.isError && (
                <p className="cortex-admin-form-error" role="alert">
                  {t(revealErrorKey(revealMutation.error))}
                </p>
              )}
            </div>
          )}
          <hr className="cortex-admin-divider" />
          <dl className="cortex-admin-meta-list">
            <div>
              <dt>{t('users.detail.userId')}</dt>
              <dd>
                <code className="cortex-admin-table-job-id">{user.id}</code>
              </dd>
            </div>
            <div>
              <dt>{t('users.detail.email')}</dt>
              <dd>{email}</dd>
            </div>
            {user.username && (
              <div>
                <dt>{t('users.detail.username')}</dt>
                <dd>{user.username}</dd>
              </div>
            )}
            <div>
              <dt>{t('users.detail.role')}</dt>
              <dd>{roleLabel(t, user.role, user.roleName)}</dd>
            </div>
            <div>
              <dt>{t('users.detail.status')}</dt>
              <dd>
                <StatusPill
                  tone={user.status === 'ACTIVE' ? 'success' : 'warning'}
                  label={statusLabel(t, user.status)}
                />
              </dd>
            </div>
            <div>
              <dt>{t('users.detail.emailConfirmed')}</dt>
              <dd>
                <Timestamp value={user.emailConfirmedAt} />
              </dd>
            </div>
            <div>
              <dt>{t('users.detail.signInMethods')}</dt>
              <dd>
                {user.signInMethods?.length
                  ? user.signInMethods.map((method) => signInMethodLabel(t, method)).join(', ')
                  : '—'}
              </dd>
            </div>
            <div>
              <dt>{t('users.detail.totp')}</dt>
              <dd>{user.totpEnabled ? t('users.detail.totpOn') : t('users.detail.totpOff')}</dd>
            </div>
            {user.lockedUntil && (
              <div>
                <dt>{t('users.detail.lockedUntil')}</dt>
                <dd>
                  <Timestamp value={user.lockedUntil} />
                </dd>
              </div>
            )}
            {user.adminDisabled && (
              <div>
                <dt>{t('users.detail.adminDisabled')}</dt>
                <dd>{t('users.detail.yes')}</dd>
              </div>
            )}
            <div>
              <dt>{t('users.detail.registered')}</dt>
              <dd>
                <Timestamp value={user.createdAt} />
              </dd>
            </div>
            <div>
              <dt>{t('users.detail.lastUpdated')}</dt>
              <dd>
                <Timestamp value={user.updatedAt} />
              </dd>
            </div>
          </dl>
        </section>

        <section className="cortex-admin-panel">
          <header className="cortex-admin-section-heading">
            <div>
              <h2>{t('users.detail.access')}</h2>
              <p>{t('users.detail.accessHint')}</p>
            </div>
          </header>
          {manageable ? (
            <>
              <div className="cortex-admin-field">
                <label htmlFor="user-role">{t('users.detail.role')}</label>
                <select
                  id="user-role"
                  value={role || user.role || 'MEMBER'}
                  disabled={assignable.length === 0}
                  onChange={(event) => {
                    setRole(event.target.value);
                    setRoleErrorKey('');
                  }}
                >
                  <RoleOptions
                    roles={assignable}
                    current={user.role}
                    names={{ ...(user.role ? { [user.role]: user.roleName } : {}), ...names }}
                  />
                </select>
              </div>
              <button
                type="button"
                className="cortex-admin-btn cortex-admin-btn--primary"
                onClick={saveRole}
                disabled={updateMutation.isPending || (role || user.role) === user.role}
              >
                {updateMutation.isPending ? t('users.detail.saving') : t('users.detail.saveRole')}
              </button>
              {roleErrorKey && (
                <p className="cortex-admin-form-error" role="alert">
                  {t(roleErrorKey)}
                </p>
              )}
              <hr className="cortex-admin-divider" />
              <button
                type="button"
                className={
                  nextStatus === 'SUSPENDED'
                    ? 'cortex-admin-btn cortex-admin-btn--danger'
                    : 'cortex-admin-btn'
                }
                onClick={() =>
                  updateMutation.mutate({ id: parsedId.data, changes: { status: nextStatus } })
                }
                disabled={updateMutation.isPending}
              >
                {nextStatus === 'SUSPENDED'
                  ? t('users.detail.suspend')
                  : t('users.detail.reactivate')}
              </button>
              {updateError && (
                <p className="cortex-admin-form-error" role="alert">
                  {updateError.detail}
                </p>
              )}
              {updateMutation.isSuccess && (
                <p className="cortex-admin-form-success">{t('users.detail.updated')}</p>
              )}
              {totpResettable && (
                <>
                  <hr className="cortex-admin-divider" />
                  <p className="cortex-admin-page-description">{t('users.detail.totpResetHint')}</p>
                  <button
                    type="button"
                    className="cortex-admin-btn cortex-admin-btn--danger"
                    onClick={() => {
                      resetTotpMutation.reset();
                      setConfirmingTotpReset(true);
                    }}
                  >
                    {t('users.detail.totpReset')}
                  </button>
                </>
              )}
              {resetTotpMutation.isSuccess && (
                <p className="cortex-admin-form-success">{t('users.detail.totpResetDone')}</p>
              )}
            </>
          ) : (
            <p className="cortex-admin-stale">{t('users.readOnlyAdminAccount')}</p>
          )}
        </section>
      </div>
      {confirmingTotpReset && (
        <ConfirmDialog
          title={t('users.detail.totpResetTitle')}
          message={t('users.detail.totpResetMessage', { name: user.name || user.email })}
          confirmLabel={t('users.detail.totpResetConfirm')}
          pending={resetTotpMutation.isPending}
          error={totpResetError}
          onConfirm={resetTotp}
          onClose={() => setConfirmingTotpReset(false)}
        />
      )}

      <UserActivitySection userId={parsedId.data} />
    </div>
  );
}
