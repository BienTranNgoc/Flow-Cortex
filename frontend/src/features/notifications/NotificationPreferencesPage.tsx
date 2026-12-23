import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { useOutletContext } from 'react-router-dom';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import type { NotificationPreferencesOutlet } from './NotificationPreferencesLayout';
import { NotificationsHeader } from './NotificationsHeader';
import { usePreferenceFields, type PreferenceField } from './usePreferences';
import './NotificationPreferencesPage.css';

export function NotificationPreferencesPage() {
  return (
    <div className="notifications-page">
      <NotificationsHeader />
      <NotificationPreferencesPanel />
    </div>
  );
}

export function NotificationPreferencesPanel({ quick = false }: Readonly<{ quick?: boolean }>) {
  const { t } = useTranslation();
  const idBase = useId();
  const { query, update } = useOutletContext<NotificationPreferencesOutlet>();
  const fields = usePreferenceFields();

  return (
    <section className="notification-preferences page-card" aria-labelledby={`${idBase}-title`}>
      <h2 id={`${idBase}-title`} className="page-section__title">
        {t(quick ? 'notifications.preferences.quickTitle' : 'notifications.preferences.title')}
      </h2>
      <p className="notification-preferences__lede">
        {t(quick ? 'notifications.preferences.quickLede' : 'notifications.preferences.lede')}
      </p>

      {query.isLoading && <Skeleton shape="row" count={3} />}
      {query.isError && !query.data && (
        <StatusBlock
          kind="error"
          message={t('notifications.preferences.loadError')}
          action={{ label: t('notifications.retry'), onClick: () => void query.refetch() }}
        />
      )}
      {query.data && (
        <ul className="notification-preferences__list">
          {fields.map((field: PreferenceField) => {
            const labelId = `${idBase}-${field}-label`;
            const descriptionId = `${idBase}-${field}-description`;
            const checked = query.data[field] ?? true;
            return (
              <li key={field} className="notification-preferences__item">
                <div className="notification-preferences__text">
                  <span id={labelId} className="notification-preferences__label">
                    {t(`notifications.preferences.${field}.label`)}
                  </span>
                  <span id={descriptionId} className="notification-preferences__description">
                    {t(`notifications.preferences.${field}.description`)}
                  </span>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={checked}
                  aria-labelledby={labelId}
                  aria-describedby={descriptionId}
                  className="notification-preferences__switch"
                  onClick={() => update.mutate({ [field]: !checked })}
                >
                  <span className="notification-preferences__thumb" aria-hidden="true" />
                </button>
              </li>
            );
          })}
        </ul>
      )}

      <p className="notification-preferences__note">{t('notifications.preferences.alwaysSent')}</p>
      {update.isError && (
        <p role="alert" className="form-error">
          {t('notifications.preferences.saveError')}
        </p>
      )}
    </section>
  );
}
