import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { NavLink } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import './NotificationsPage.css';

export function NotificationsHeader({ actions }: Readonly<{ actions?: ReactNode }>) {
  const { t } = useTranslation();
  return (
    <header className="notifications-header">
      <PageHeading
        title={t('notifications.title')}
        lede={t('notifications.lede')}
        actions={actions}
      />
      <nav className="page-tabs page-tabs--pills" aria-label={t('notifications.navigation')}>
        <NavLink className="page-tabs__item" to="/notifications" end>
          {t('notifications.inboxTab')}
        </NavLink>
        <NavLink className="page-tabs__item" to="/notifications/preferences">
          {t('notifications.preferences.title')}
        </NavLink>
      </nav>
    </header>
  );
}
