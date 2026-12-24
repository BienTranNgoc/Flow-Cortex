import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Outlet, useLocation } from 'react-router-dom';
import { useSaveUi } from '../features/auth/useAccountPreferences';
import { SaleStrip } from '../features/billing/SaleStrip';
import { AccountPreferencesSync } from './AccountPreferencesSync';
import { Footer } from './Footer';
import { NetworkStatus } from './NetworkStatus.tsx';
import { routeFocusTarget } from './routeFocus';
import { Sidebar } from './sidebar/Sidebar';
import { useIsDesktop, useShownSidebarMode, useSidebarMode } from './sidebar/sidebarMode';
import { Topbar } from './Topbar';
import { useTheme } from './useTheme';

/** Signed-in shell: sidebar, topbar, page canvas and footer. User administration lives in the admin SPA. */
export function Layout() {
  const { t } = useTranslation();
  const { mode, setMode, toggle } = useSidebarMode();
  const { theme, setTheme } = useTheme();
  const saveUi = useSaveUi();
  const isDesktop = useIsDesktop();
  const [drawerOpen, setDrawerOpen] = useState(false);
  const mainRef = useRef<HTMLElement>(null);
  const { pathname, state } = useLocation();
  const { shown, inChat, toggleInChat } = useShownSidebarMode(mode, pathname);
  const previousPath = useRef(pathname);

  useEffect(() => {
    if (isDesktop && drawerOpen) {
      setDrawerOpen(false);
      mainRef.current?.focus();
    }
  }, [isDesktop, drawerOpen]);

  // Only a path change moves focus: not the first render, nor a page clearing its own router state.
  useEffect(() => {
    if (previousPath.current === pathname) return;
    previousPath.current = pathname;
    const main = mainRef.current;
    if (!main) return;
    const heading = main.querySelector('h1');
    const target = routeFocusTarget({ state, hasHeading: heading !== null });
    if (target === 'page') return;
    if (target === 'heading' && heading) {
      if (!heading.hasAttribute('tabindex')) heading.setAttribute('tabindex', '-1');
      heading.focus();
    } else {
      main.focus();
    }
  }, [pathname, state]);

  return (
    <div className="app-shell" data-sidebar={isDesktop ? shown : 'drawer'}>
      <NetworkStatus />
      <AccountPreferencesSync
        theme={theme}
        setTheme={setTheme}
        sidebarMode={mode}
        setSidebarMode={setMode}
      />
      <a
        href="#main"
        className="skip-link"
        onClick={(event) => {
          event.preventDefault();
          mainRef.current?.focus();
        }}
      >
        {t('common.shell.skipToContent')}
      </a>
      <Sidebar
        isDesktop={isDesktop}
        mode={shown}
        onToggleMode={() => {
          if (inChat) {
            toggleInChat();
            return;
          }
          toggle();
          saveUi.mutate({ sidebarMode: mode === 'pinned' ? 'rail' : 'pinned' });
        }}
        drawerOpen={drawerOpen}
        onDrawerOpenChange={setDrawerOpen}
      />
      <div className="app-column">
        <SaleStrip />
        <Topbar
          showMenuButton={!isDesktop}
          drawerOpen={drawerOpen}
          onOpenMenu={() => setDrawerOpen(true)}
          theme={theme}
          onToggleTheme={() => {
            const next = theme === 'light' ? 'dark' : 'light';
            setTheme(next);
            saveUi.mutate({ theme: next });
          }}
        />
        <main id="main" ref={mainRef} className="app-main" tabIndex={-1}>
          <Outlet />
        </main>
        <Footer />
      </div>
    </div>
  );
}
