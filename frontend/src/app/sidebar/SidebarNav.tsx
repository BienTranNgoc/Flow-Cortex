import { CaretDown, type Icon } from '@phosphor-icons/react';
import { useEffect, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, NavLink, useLocation } from 'react-router-dom';
import { DOCS_ICON, DOCS_SUB_ITEMS, matchesPath, primaryNavGroups } from './navItems';
import { useFeatures } from '../useFeatures';
import './Sidebar.css';

interface SidebarNavProps {
  /** The 72px rail: labels stay in the DOM and show as tooltips. */
  readonly rail: boolean;
  /** Called when an entry is chosen, so a drawer can close. */
  readonly onNavigate?: () => void;
}

interface EntryProps {
  readonly to: string;
  readonly label: string;
  readonly icon: Icon;
  readonly rail: boolean;
  readonly isActive: boolean;
  readonly onNavigate?: (() => void) | undefined;
}

function Entry({
  to,
  label,
  icon: EntryIcon,
  rail,
  isActive,
  onNavigate,
}: Readonly<EntryProps>) {
  return (
    <Link
      to={to}
      onClick={onNavigate}
      className={isActive ? 'sidebar-nav__link is-current' : 'sidebar-nav__link'}
      aria-current={isActive ? 'page' : undefined}
    >
      <EntryIcon
        className="sidebar-nav__icon"
        size={20}
        weight={isActive ? 'fill' : 'regular'}
        aria-hidden="true"
      />
      <span className="sidebar-nav__label">{label}</span>
      {rail && (
        <span className="sidebar-nav__tip" aria-hidden="true">
          {label}
        </span>
      )}
    </Link>
  );
}

export function SidebarNav({ rail, onNavigate }: Readonly<SidebarNavProps>) {
  const { t } = useTranslation();
  const { pathname } = useLocation();
  const { chat, community, filmStudio } = useFeatures();
  const onDocs = pathname.startsWith('/docs');
  const [docsOpen, setDocsOpen] = useState(onDocs);
  const docsListId = useId();

  useEffect(() => {
    if (onDocs) setDocsOpen(true);
  }, [onDocs]);

  const DocsIcon = DOCS_ICON;
  const docsLabel = t('common.nav.docs');
  const groups = primaryNavGroups(t, { chat, community, filmStudio });

  return (
    <nav className="sidebar-nav" aria-label={t('common.nav.label')}>
      {groups.map((group, groupIndex) => (
        <div key={group.id} className="sidebar-nav__group">
          {groupIndex > 0 && rail && <div className="sidebar-nav__divider" aria-hidden="true" />}
          {!rail && <div className="sidebar-nav__group-label">{group.label}</div>}
          <ul className="sidebar-nav__list">
            {group.items.map((item) => (
              <li key={item.to}>
                <Entry
                  to={item.to}
                  label={item.label}
                  icon={item.icon}
                  isActive={matchesPath(pathname, item.paths)}
                  rail={rail}
                  onNavigate={onNavigate}
                />
              </li>
            ))}
            {group.id === 'system' && (
              <li>
                {rail ? (
                  <Entry
                    to="/docs"
                    label={docsLabel}
                    icon={DOCS_ICON}
                    isActive={onDocs}
                    rail
                    onNavigate={onNavigate}
                  />
                ) : (
                  <>
                    <button
                      type="button"
                      className={onDocs ? 'sidebar-nav__link is-current' : 'sidebar-nav__link'}
                      aria-expanded={docsOpen}
                      aria-controls={docsOpen ? docsListId : undefined}
                      onClick={() => setDocsOpen((open) => !open)}
                    >
                      <DocsIcon
                        className="sidebar-nav__icon"
                        size={20}
                        weight={onDocs ? 'fill' : 'regular'}
                        aria-hidden="true"
                      />
                      <span className="sidebar-nav__label">{docsLabel}</span>
                      <CaretDown
                        className={docsOpen ? 'sidebar-nav__caret is-open' : 'sidebar-nav__caret'}
                        size={16}
                        aria-hidden="true"
                      />
                    </button>
                    {docsOpen && (
                      <ul
                        id={docsListId}
                        className="sidebar-nav__sublist"
                        aria-label={t('common.nav.docsGroup')}
                      >
                        {DOCS_SUB_ITEMS.map((item) => (
                          <li key={item.to}>
                            <NavLink
                              to={item.to}
                              end={item.to === '/docs'}
                              onClick={onNavigate}
                              className={({ isActive }) =>
                                isActive
                                  ? 'sidebar-nav__sublink is-current'
                                  : 'sidebar-nav__sublink'
                              }
                            >
                              {t(item.labelKey)}
                            </NavLink>
                          </li>
                        ))}
                      </ul>
                    )}
                  </>
                )}
              </li>
            )}
          </ul>
        </div>
      ))}
    </nav>
  );
}
