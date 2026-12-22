import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { Pager } from '../../app/AdminList';
import { EmptyState } from '../../app/EmptyState';
import { ListSearchToolbar } from '../../app/ListSearchToolbar';
import { PageHeading } from '../../app/PageHeading';
import { TableRegion } from '../../app/TableRegion';
import { useListFilters } from '../../app/useListFilters';
import { usePageTitle } from '../../app/usePageTitle';
import { roleLabel } from '../users/enumLabels';
import { DEFAULT_USERS_PARAMS, MAX_SEARCH_LENGTH } from '../users/usersQueryParams';
import { useUsersQuery } from '../users/useUsers';

/** Finds the member whose wallet to open; the newest accounts are listed until a search is made. */
export function CreditsPage() {
  const { t } = useTranslation();
  usePageTitle(t('credits.title'));
  const filters = useListFilters<string>();
  const users = useUsersQuery({
    ...DEFAULT_USERS_PARAMS,
    q: filters.q.slice(0, MAX_SEARCH_LENGTH).trim(),
    page: filters.page,
  });
  const page = users.data;

  return (
    <div>
      <PageHeading
        eyebrow={t('credits.eyebrow')}
        title={t('credits.title')}
        description={t('credits.description')}
      />
      <ListSearchToolbar filters={filters} keyPrefix="credits" />
      {users.isPending && (
        <output className="cortex-admin-loading">{t('credits.members.loading')}</output>
      )}
      {users.isError && (
        <div className="cortex-admin-error">
          <p role="alert">{t('credits.members.loadError')}</p>
          <button type="button" className="cortex-admin-btn" onClick={() => void users.refetch()}>
            {t('credits.retry')}
          </button>
        </div>
      )}
      {page?.items.length === 0 && <EmptyState title={t('credits.members.empty')} />}
      {page && page.items.length > 0 && (
        <TableRegion label={t('credits.members.tableLabel')} busy={users.isPlaceholderData}>
          <table className="cortex-admin-table">
            <thead>
              <tr>
                <th scope="col">{t('credits.members.name')}</th>
                <th scope="col">{t('credits.members.email')}</th>
                <th scope="col">{t('credits.members.role')}</th>
                <th scope="col">{t('credits.members.wallet')}</th>
              </tr>
            </thead>
            <tbody>
              {page.items.map((user) => (
                <tr key={user.id}>
                  <td data-label={t('credits.members.name')}>{user.name || '—'}</td>
                  <td data-label={t('credits.members.email')}>{user.email}</td>
                  <td data-label={t('credits.members.role')}>
                    {roleLabel(t, user.role, user.roleName)}
                  </td>
                  <td data-label={t('credits.members.wallet')}>
                    <Link
                      className="cortex-admin-link"
                      to={`/credits/${user.id}`}
                      aria-label={t('credits.members.openLabel', { name: user.name || user.email })}
                    >
                      {t('credits.members.open')}
                    </Link>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </TableRegion>
      )}
      {page && (page.items.length > 0 || page.page > 0) && (
        <Pager
          page={page.page}
          size={page.size}
          total={page.total}
          nounKey="credits.members.noun"
          onPageChange={filters.setPage}
        />
      )}
    </div>
  );
}
