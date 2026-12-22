import {
  authHeaders,
  getAdminChatSettings,
  updateAdminChatSettings,
  type AdminChatSettings,
} from '@flow-cortex/api-client';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId } from 'react';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import { PageHeading } from '../../app/PageHeading';
import { can } from '../../app/permissions';
import { StatusPill } from '../../app/StatusPill';
import { usePageTitle } from '../../app/usePageTitle';
import { useMeQuery } from '../auth/useAuth';
import { unwrapSupport } from '../support/unwrapSupport';
import { formatVietnamTime } from '../support/vietnamTime';
import './chat.css';

const SETTINGS_KEY = ['admin', 'chat', 'settings'] as const;

function lastChange(settings: AdminChatSettings, t: TFunction): string | null {
  if (!settings.updatedAt) return null;
  const state = t(settings.enabled ? 'chat.settings.stateOn' : 'chat.settings.stateOff');
  const at = formatVietnamTime(settings.updatedAt);
  return settings.updatedBy
    ? t('chat.settings.changedBy', { state, who: settings.updatedBy, at })
    : t('chat.settings.changedAt', { state, at });
}

export function ChatSettingsPage() {
  const { t } = useTranslation();
  usePageTitle(t('chat.settings.title'));
  const canUpdate = can(useMeQuery().data, 'platform.setting.update');
  const queryClient = useQueryClient();
  const toggleId = useId();
  const changeId = useId();
  const settingsQuery = useQuery({
    queryKey: SETTINGS_KEY,
    queryFn: () => unwrapSupport(getAdminChatSettings(authHeaders())),
  });
  const update = useMutation({
    mutationFn: (enabled: boolean) =>
      unwrapSupport(updateAdminChatSettings({ enabled }, authHeaders())),
    onSuccess: (settings) => queryClient.setQueryData(SETTINGS_KEY, settings),
    onError: () => queryClient.invalidateQueries({ queryKey: SETTINGS_KEY }),
  });
  const settings = settingsQuery.data;
  const change = settings ? lastChange(settings, t) : null;

  return (
    <main>
      <PageHeading
        eyebrow={t('chat.settings.eyebrow')}
        title={t('chat.settings.title')}
        description={t('chat.settings.description')}
      />

      {settingsQuery.isPending && (
        <output className="cortex-admin-loading">{t('chat.common.loading')}</output>
      )}
      {settingsQuery.isError && !settings && (
        <div className="cortex-admin-error">
          <p>{t('chat.common.loadFailed')}</p>
          <button type="button" className="cortex-admin-btn" onClick={() => settingsQuery.refetch()}>
            {t('chat.common.retry')}
          </button>
        </div>
      )}
      {settings && (
        <section className="cortex-admin-panel chat-settings">
          {canUpdate ? (
            <div className="chat-switch">
              <input
                id={toggleId}
                type="checkbox"
                role="switch"
                checked={settings.enabled}
                aria-disabled={update.isPending}
                aria-describedby={change ? changeId : undefined}
                onChange={(event) => {
                  if (!update.isPending) update.mutate(event.target.checked);
                }}
              />
              <label htmlFor={toggleId}>{t('chat.settings.toggle')}</label>
            </div>
          ) : (
            <div className="chat-readonly">
              <span className="chat-readonly__label">{t('chat.settings.toggle')}</span>
              <StatusPill
                tone={settings.enabled ? 'success' : 'muted'}
                label={t(settings.enabled ? 'chat.settings.stateOn' : 'chat.settings.stateOff')}
              />
            </div>
          )}
          {!canUpdate && <p className="chat-settings-change">{t('chat.settings.readOnly')}</p>}
          {change && (
            <p id={changeId} className="chat-settings-change">
              {change}
            </p>
          )}
          {update.isError && (
            <p role="alert" className="cortex-admin-form-error">
              {t('chat.common.saveFailed')}
            </p>
          )}
        </section>
      )}
    </main>
  );
}
