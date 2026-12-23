import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { StatusBlock } from '../../../app/StatusBlock';
import { formatDateTime, formatNumber } from '../../../lib/format';
import { activeLocale } from '../../../lib/i18n';
import { problemDetailOf } from '../../../lib/problemMessage';
import { useAccessLog } from './useSharing';

const ACCESS_TIME = { dateStyle: 'medium', timeStyle: 'short' } as const;

/** Who opened the link and when; read only once the owner unfolds it. */
export function ShareAccessLog({ workflowId }: Readonly<{ workflowId: string }>) {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);
  const log = useAccessLog(workflowId, open);
  const locale = activeLocale();
  const entries = log.data?.pages.flatMap((page) => page.data ?? []) ?? [];
  const total = log.data?.pages[0]?.meta?.total7d ?? 0;

  return (
    <details
      className="share-section"
      open={open}
      onToggle={(event) => setOpen(event.currentTarget.open)}
    >
      <summary>{t('sharing.log.heading')}</summary>
      {open && log.isPending && <p role="status">{t('sharing.log.loading')}</p>}
      {log.isError && (
        <StatusBlock
          kind="error"
          message={problemDetailOf(log.error) ?? t('sharing.log.loadError')}
          action={{ label: t('common.state.retry'), onClick: () => void log.refetch() }}
        />
      )}
      {log.isSuccess && (
        <p className="share-hint">
          {t('sharing.log.total', { count: total, n: formatNumber(total, locale) })}
        </p>
      )}
      {log.isSuccess && entries.length === 0 && (
        <p className="share-hint">{t('sharing.log.empty')}</p>
      )}
      {entries.length > 0 && (
        <ul className="share-list">
          {entries.map((entry) => (
            <li key={entry.id}>
              <span className="share-list__name">
                {entry.userId
                  ? (entry.name ?? t('sharing.people.unknown'))
                  : t('sharing.log.visitor')}
              </span>
              {entry.accessedAt && (
                <time className="share-hint" dateTime={entry.accessedAt}>
                  {formatDateTime(entry.accessedAt, locale, ACCESS_TIME)}
                </time>
              )}
              {entry.network && <span className="share-hint">{entry.network}</span>}
            </li>
          ))}
        </ul>
      )}
      {log.hasNextPage && (
        <button
          type="button"
          disabled={log.isFetchingNextPage}
          onClick={() => void log.fetchNextPage()}
        >
          {t('sharing.more')}
        </button>
      )}
    </details>
  );
}
