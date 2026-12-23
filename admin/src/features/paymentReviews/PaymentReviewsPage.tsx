import { ApiError, authHeaders, listPaymentReviews } from '@flow-cortex/api-client';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { Pager } from '../../app/AdminList';
import { EmptyState } from '../../app/EmptyState';
import { PageHeading } from '../../app/PageHeading';
import { can } from '../../app/permissions';
import { TableRegion } from '../../app/TableRegion';
import { usePageTitle } from '../../app/usePageTitle';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { useMeQuery } from '../auth/useAuth';
import { unwrapSupport } from '../support/unwrapSupport';
import { formatVietnamTime } from '../support/vietnamTime';

const PAGE_SIZE = 25;

/** Payments the system does not settle by itself, newest first. Reading changes no credit. */
export function PaymentReviewsPage() {
  const { t } = useTranslation();
  usePageTitle(t('paymentReviews.title'));
  const canOpenWallet = can(useMeQuery().data, 'user.account.view');
  const [page, setPage] = useState(0);
  const query = useQuery({
    queryKey: ['admin', 'payment-reviews', page],
    queryFn: () => unwrapSupport(listPaymentReviews({ page, size: PAGE_SIZE }, authHeaders())),
    placeholderData: keepPreviousData,
  });
  const data = query.data;
  const forbidden = query.error instanceof ApiError && query.error.status === 403;
  const vnd = (amount: number) =>
    t('paymentReviews.amount', { amount: formatNumber(amount, activeLocale()) });

  return (
    <div>
      <PageHeading
        eyebrow={t('paymentReviews.eyebrow')}
        title={t('paymentReviews.title')}
        description={t('paymentReviews.description')}
      />
      {query.isPending && (
        <output className="cortex-admin-loading">{t('paymentReviews.loading')}</output>
      )}
      {query.isError && (
        <div className="cortex-admin-error" role="alert">
          <p>{t(forbidden ? 'paymentReviews.forbidden' : 'paymentReviews.loadFailed')}</p>
          {!forbidden && (
            <button type="button" className="cortex-admin-btn" onClick={() => query.refetch()}>
              {t('paymentReviews.retry')}
            </button>
          )}
        </div>
      )}
      {data?.total === 0 && (
        <EmptyState
          title={t('paymentReviews.emptyTitle')}
          description={t('paymentReviews.emptyDescription')}
        />
      )}
      {data && data.total > 0 && (
        <>
          <TableRegion label={t('paymentReviews.tableLabel')} busy={query.isFetching}>
            <table className="cortex-admin-table">
              <thead>
                <tr>
                  <th scope="col">{t('paymentReviews.columns.time')}</th>
                  <th scope="col">{t('paymentReviews.columns.reason')}</th>
                  <th scope="col">{t('paymentReviews.columns.payment')}</th>
                  <th scope="col">{t('paymentReviews.columns.amount')}</th>
                  <th scope="col">{t('paymentReviews.columns.status')}</th>
                  <th scope="col">{t('paymentReviews.columns.member')}</th>
                </tr>
              </thead>
              <tbody>
                {data.items.map((review) => (
                  <tr key={review.id}>
                    <td>{formatVietnamTime(review.createdAt)}</td>
                    <td>{t(`paymentReviews.reason.${review.reason}`)}</td>
                    <td>
                      {review.description}
                      <br />
                      <code>{review.orderRef}</code>
                    </td>
                    <td>
                      {vnd(review.amountVnd)}
                      {review.statedAmountVnd !== null &&
                        review.statedAmountVnd !== review.amountVnd && (
                          <>
                            <br />
                            {t('paymentReviews.stated', { amount: vnd(review.statedAmountVnd) })}
                          </>
                        )}
                    </td>
                    <td>{t(`paymentReviews.status.${review.status}`)}</td>
                    <td>
                      {canOpenWallet ? (
                        <Link
                          to={`/credits/${review.userId}`}
                          aria-label={t('paymentReviews.walletNamed', { order: review.orderRef })}
                        >
                          {t('paymentReviews.wallet')}
                        </Link>
                      ) : (
                        <code>{review.userId}</code>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </TableRegion>
          <Pager
            page={page}
            size={PAGE_SIZE}
            total={data.total}
            nounKey="paymentReviews.noun"
            onPageChange={setPage}
          />
        </>
      )}
    </div>
  );
}
