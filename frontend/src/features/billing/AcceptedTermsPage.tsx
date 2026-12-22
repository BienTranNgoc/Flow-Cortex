import { ApiError, type AgreementDetailResponse } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { Link, useParams } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { formatDateTime } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { LegalDocumentBody } from '../legal/LegalDocumentBody';
import { readLegalDocument } from '../legal/legalDocument';
import '../legal/legal.css';
import { usePurchaseAgreement } from './useTransactions';
import './billing.css';

const HISTORY_PATH = '/billing/transactions';

/** The payment terms one of the member's payments is under, and how we know it was this version. */
export function AcceptedTermsPage() {
  const { t } = useTranslation();
  const { transactionId = '' } = useParams();
  const agreement = usePurchaseAgreement(transactionId);
  const view = agreement.data ? readLegalDocument(agreement.data.sections) : null;
  const noTerms =
    (agreement.isSuccess && agreement.data !== null && view === null) ||
    (agreement.error instanceof ApiError && agreement.error.status === 503);

  if (agreement.data && view) {
    return (
      <div className="billing-page">
        <BackLink transactionId={transactionId} />
        <LegalDocumentBody
          view={view}
          publishedAt={agreement.data.terms.publishedAt}
          notice={<Provenance agreement={agreement.data} />}
        />
      </div>
    );
  }
  return (
    <div className="billing-page">
      {agreement.data !== null && <BackLink transactionId={transactionId} />}
      <PageHeading title={t('billing.terms.title')} />
      {agreement.isPending && <Skeleton shape="row" count={5} />}
      {agreement.data === null && (
        <StatusBlock
          kind="empty"
          message={t('billing.terms.notFound')}
          action={{ label: t('billing.detail.back'), to: HISTORY_PATH }}
        />
      )}
      {(noTerms || agreement.isError) && (
        <StatusBlock
          kind="error"
          message={t(noTerms ? 'billing.terms.unavailable' : 'billing.terms.loadError')}
          action={{ label: t('billing.terms.retry'), onClick: () => void agreement.refetch() }}
        />
      )}
    </div>
  );
}

function BackLink({ transactionId }: Readonly<{ transactionId: string }>) {
  const { t } = useTranslation();
  return (
    <Link
      to={`${HISTORY_PATH}/${encodeURIComponent(transactionId)}`}
      className="action-link billing-detail__back"
    >
      {t('billing.terms.back')}
    </Link>
  );
}

function Provenance({ agreement }: Readonly<{ agreement: AgreementDetailResponse }>) {
  const { t } = useTranslation();
  const date = formatDateTime(agreement.purchase.acceptedAt, activeLocale(), {
    dateStyle: 'long',
  });
  return (
    <p role="note" className="legal-notice">
      {t(`billing.terms.${agreement.terms.source}`, { date })}
    </p>
  );
}
