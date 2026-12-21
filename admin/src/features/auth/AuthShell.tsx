import { ThemeToggle } from '@flow-cortex/ui-kit';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { useTheme } from '../../app/useTheme';
import { AppLanguageToggle } from '../../lib/AppLanguageToggle';
import { AuthBrand } from './AuthBrand';
import './authShell.css';

export interface AuthShellProps {
  readonly children: ReactNode;
  readonly wide?: boolean;
  readonly hideBrand?: boolean;
  readonly footer?: ReactNode;
}

/** Unified Centered Single-Card shell for all pre-console auth, 2FA, and session gate screens. */
export function AuthShell({
  children,
  wide = false,
  hideBrand = false,
  footer,
}: Readonly<AuthShellProps>) {
  const { t } = useTranslation();
  const { theme, toggle: toggleTheme } = useTheme();

  return (
    <main className="auth-shell-centered">
      <div className="auth-shell-centered__tools">
        <AppLanguageToggle />
        <ThemeToggle
          theme={theme}
          onToggle={toggleTheme}
          compact
          labels={{
            switchToLight: t('common.theme.switchToLight'),
            switchToDark: t('common.theme.switchToDark'),
            light: t('common.theme.light'),
            dark: t('common.theme.dark'),
          }}
        />
      </div>

      <section className={`auth-card auth-shell__card${wide ? ' auth-card--wide' : ''}`}>
        {!hideBrand && <AuthBrand />}
        {children}
        {footer}
      </section>

      <p className="auth-shell-centered__copyright">{t('auth.shell.copyright')}</p>
    </main>
  );
}
