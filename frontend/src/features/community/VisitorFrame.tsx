import { NodiMark, ThemeToggle } from '@flow-cortex/ui-kit';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, Outlet, useLocation, useMatch } from 'react-router-dom';
import { useTheme } from '../../app/useTheme';
import { AppLanguageToggle } from '../../lib/AppLanguageToggle';
import { useAuthToken, useSessionReady } from '../auth/useAuth';
import './community.css';

/**
 * Lets a signed-out visitor stay on a member page, in a plain frame with a way to sign in. Every
 * other route, and every signed-in member, gets `children`: the guarded app shell.
 */
export function VisitorFrame({ children }: Readonly<{ children: ReactNode }>) {
  const onMemberPage = useMatch('/u/:username') !== null;
  const signedIn = useAuthToken() !== null;
  const ready = useSessionReady();
  return onMemberPage && ready && !signedIn ? <VisitorShell /> : <>{children}</>;
}

function VisitorShell() {
  const { t } = useTranslation();
  const { theme, toggle } = useTheme();
  const { pathname, search } = useLocation();

  return (
    <div className="community-visitor">
      <header className="community-visitor__header">
        <Link to="/" className="community-visitor__brand" aria-label={t('common.nav.homeLink')}>
          <NodiMark size={28} />
          <span>{t('common.nav.brand')}</span>
        </Link>
        <div className="community-visitor__actions">
          <AppLanguageToggle />
          <ThemeToggle
            theme={theme}
            onToggle={toggle}
            compact
            labels={{
              switchToLight: t('common.theme.switchToLight'),
              switchToDark: t('common.theme.switchToDark'),
              light: t('common.theme.light'),
              dark: t('common.theme.dark'),
            }}
          />
          <Link to="/login" state={{ from: pathname + search }} className="action-link">
            {t('community.page.signIn')}
          </Link>
        </div>
      </header>
      <main className="community-visitor__main">
        <Outlet />
      </main>
    </div>
  );
}
