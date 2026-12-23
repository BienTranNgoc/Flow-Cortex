import { useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, Outlet, useLocation, useOutletContext } from 'react-router-dom';
import { matchesPath, sectionTabs, type SectionId } from '../sidebar/navItems';
import { useFeatures } from '../useFeatures';
import './pageTemplates.css';
import './SectionFrame.css';

/** The pages behind one sidebar entry, each keeping its own address, with a menu to move between them. */
export function SectionFrame({ section }: Readonly<{ section: SectionId }>) {
  const { t } = useTranslation();
  const { pathname } = useLocation();
  const context = useOutletContext();
  const { drive, trash } = useFeatures();
  const menuRef = useRef<HTMLElement>(null);

  // On a phone the row is wider than the screen; the current tab must not start outside it.
  useEffect(() => {
    menuRef.current
      ?.querySelector('[aria-current="page"]')
      ?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
  }, [pathname, drive, trash]);

  return (
    <div className={`section-frame section-frame--${section}`}>
      <nav ref={menuRef} className="page-tabs" aria-label={t(`common.nav.${section}`)}>
        {sectionTabs(section, { drive, trash }).map((tab) => (
          <Link
            key={tab.to}
            to={tab.to}
            className="page-tabs__item"
            aria-current={matchesPath(pathname, tab.paths) ? 'page' : undefined}
          >
            {t(tab.labelKey)}
          </Link>
        ))}
      </nav>
      <div className="section-frame__page">
        <Outlet context={context} />
      </div>
    </div>
  );
}
