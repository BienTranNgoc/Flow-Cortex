import { Envelope, Prohibit, SignOut } from '@phosphor-icons/react';
import { Trans, useTranslation } from 'react-i18next';
import { AuthShell } from '../../features/auth/AuthShell';
import { logout } from '../../features/auth/useAuth';
import { usePageTitle } from '../usePageTitle';

/** Shown to a deactivated admin instead of the console: no admin call is made, only sign-out is offered. */
export function AdminDisabledPage({ email }: Readonly<{ email: string | undefined }>) {
  const { t } = useTranslation();
  usePageTitle(t('common.shell.disabled.title'));
  return (
    <AuthShell>
      <div className="auth-gate">
        <span className="auth-gate__icon auth-gate__icon--danger" aria-hidden="true">
          <Prohibit size={24} />
        </span>
        <h1>{t('common.shell.disabled.title')}</h1>
        {email && (
          <span className="auth-gate__email">
            <Envelope aria-hidden="true" size={14} />
            {email}
          </span>
        )}
        <p>
          {email ? (
            <Trans
              i18nKey="common.shell.disabled.messageWithEmail"
              values={{ email }}
              components={{ account: <strong /> }}
            />
          ) : (
            t('common.shell.disabled.message')
          )}
        </p>
        <div className="auth-gate__actions">
          <button type="button" className="auth-form__submit" onClick={() => void logout()}>
            <SignOut aria-hidden="true" size={16} />
            {t('common.shell.disabled.signOut')}
          </button>
        </div>
      </div>
    </AuthShell>
  );
}
