import { Envelope, ShieldSlash, SignOut } from '@phosphor-icons/react';
import { Trans, useTranslation } from 'react-i18next';
import { AuthShell } from '../../features/auth/AuthShell';
import { logout } from '../../features/auth/useAuth';
import { usePageTitle } from '../usePageTitle';

export function NoAccessPage({ email }: Readonly<{ email: string | undefined }>) {
  const { t } = useTranslation();
  usePageTitle(t('common.shell.noAccess.title'));
  return (
    <AuthShell>
      <div className="auth-gate">
        <span className="auth-gate__icon auth-gate__icon--warning" aria-hidden="true">
          <ShieldSlash size={24} />
        </span>
        <h1>{t('common.shell.noAccess.title')}</h1>
        {email && (
          <span className="auth-gate__email">
            <Envelope aria-hidden="true" size={14} />
            {email}
          </span>
        )}
        <p>
          {email ? (
            <Trans
              i18nKey="common.shell.noAccess.messageWithEmail"
              values={{ email }}
              components={{ account: <strong /> }}
            />
          ) : (
            t('common.shell.noAccess.message')
          )}
        </p>
        <div className="auth-gate__actions">
          <button type="button" className="auth-form__submit" onClick={() => void logout()}>
            <SignOut aria-hidden="true" size={16} />
            {t('common.shell.noAccess.signOut')}
          </button>
        </div>
      </div>
    </AuthShell>
  );
}
