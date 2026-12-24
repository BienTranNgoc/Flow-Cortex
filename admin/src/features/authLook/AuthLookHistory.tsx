import type { AuthLookHistoryEntry, AuthLookValues } from '@flow-cortex/api-client';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Pager } from '../../app/AdminList';
import { TableRegion } from '../../app/TableRegion';
import { changeKind, formatAt, type ChangeKind } from './schedule';
import { HISTORY_PAGE_SIZE, useScheduleHistory } from './useAuthLookSchedule';

export function AuthLookHistory() {
  const { t } = useTranslation();
  const [page, setPage] = useState(0);
  const query = useScheduleHistory(page);
  const data = query.data;

  const lookName = (values: AuthLookValues) => t(`authLook.looks.${values.look}.name`);
  const until = (values: AuthLookValues) =>
    t('authLook.history.until', { look: lookName(values), end: formatAt(values.endsAt) });
  const range = (values: AuthLookValues) =>
    t('authLook.history.range', {
      start: formatAt(values.startsAt),
      end: formatAt(values.endsAt),
    });

  const sides = (
    kind: ChangeKind,
    { previousValue: before, newValue: after }: AuthLookHistoryEntry,
  ): [string, string] => {
    const none = t('authLook.history.noSchedule');
    if (kind === 'deleted') return [before ? range(before) : none, t('authLook.history.removed')];
    if (kind === 'turnedOn') return [none, after ? until(after) : none];
    if (kind === 'scheduled') return [none, after ? range(after) : none];
    // What shows next is another row's business: a replaced look never gave way to the default.
    if (kind === 'endedNow') return [before ? until(before) : none, after ? until(after) : none];
    return [before ? formatAt(before.endsAt) : none, after ? formatAt(after.endsAt) : none];
  };

  return (
    <section className="auth-look-section">
      <h2>{t('authLook.history.title')}</h2>
      {query.isPending && (
        <output className="cortex-admin-loading">{t('authLook.history.loading')}</output>
      )}
      {query.isError && (
        <div className="cortex-admin-error">
          <p>{t('authLook.history.loadFailed')}</p>
          <button type="button" className="cortex-admin-btn" onClick={() => query.refetch()}>
            {t('authLook.retry')}
          </button>
        </div>
      )}
      {data?.items.length === 0 && <p className="auth-look-muted">{t('authLook.history.empty')}</p>}
      {data && data.items.length > 0 && (
        <>
          <TableRegion label={t('authLook.history.title')} busy={query.isFetching}>
            <table className="cortex-admin-table">
              <thead>
                <tr>
                  <th scope="col">{t('authLook.history.columns.time')}</th>
                  <th scope="col">{t('authLook.history.columns.actor')}</th>
                  <th scope="col">{t('authLook.history.columns.action')}</th>
                  <th scope="col">{t('authLook.history.columns.before')}</th>
                  <th scope="col">{t('authLook.history.columns.after')}</th>
                </tr>
              </thead>
              <tbody>
                {data.items.map((entry, index) => {
                  const kind = changeKind(entry);
                  const [before, after] = sides(kind, entry);
                  const values = entry.newValue ?? entry.previousValue;
                  return (
                    // Entries carry no id and two can share an instant.
                    <tr key={`${entry.changedAt}-${index}`}>
                      <td data-label={t('authLook.history.columns.time')}>
                        {formatAt(entry.changedAt)}
                      </td>
                      <td data-label={t('authLook.history.columns.actor')}>
                        {entry.changedBy ?? t('authLook.history.deletedAccount')}
                      </td>
                      <td data-label={t('authLook.history.columns.action')}>
                        {t(`authLook.history.actions.${kind}`, {
                          look: values ? lookName(values) : '',
                        })}
                      </td>
                      <td data-label={t('authLook.history.columns.before')}>{before}</td>
                      <td data-label={t('authLook.history.columns.after')}>{after}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </TableRegion>
          <Pager
            page={page}
            size={HISTORY_PAGE_SIZE}
            total={data.total}
            nounKey="authLook.history.noun"
            onPageChange={setPage}
          />
        </>
      )}
    </section>
  );
}
