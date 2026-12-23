import { ApiError } from '@flow-cortex/api-client';
import { ArrowLeft } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { Link, useParams } from 'react-router-dom';
import { z } from 'zod';
import { MetricCard } from '../../app/MetricCard';
import { PageHeading } from '../../app/PageHeading';
import { can } from '../../app/permissions';
import { usePageTitle } from '../../app/usePageTitle';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { useMeQuery } from '../auth/useAuth';
import { useUserQuery } from '../users/useUsers';
import { AdjustCreditForm } from './AdjustCreditForm';
import { MemberCreditLedger } from './MemberCreditLedger';
import { useMemberCredits } from './useMemberCredits';
import './credits.css';

const userIdSchema = z.string().uuid();

/** One member's wallet: balance, the adjustment form for a holder of its permission, and the ledger. */
export function MemberCreditsPage() {
  const { t } = useTranslation();
  usePageTitle(t('credits.member.title'));
  const locale = activeLocale();
  const canAdjust = can(useMeQuery().data, 'user.account.adjust_credit');
  const parsedId = userIdSchema.safeParse(useParams().userId);
  const userId = parsedId.success ? parsedId.data : '';
  const user = useUserQuery(userId).data;
  const wallet = useMemberCredits(userId);
  const memberName = user?.name || user?.email || t('credits.member.fallback');

  let body;
  if (wallet.data) {
    body = (
      <>
        <div className="cortex-admin-metric-grid">
          <MetricCard
            label={t('credits.member.balance')}
            value={formatNumber(wallet.data.balance, locale)}
          />
          <MetricCard
            label={t('credits.member.granted')}
            value={formatNumber(wallet.data.granted, locale)}
            hint={t('credits.member.grantedHint')}
          />
        </div>
        {canAdjust && (
          <section className="cortex-admin-panel" aria-labelledby="adjust-credit-title">
            <header className="cortex-admin-section-heading">
              <div>
                <h2 id="adjust-credit-title">{t('credits.form.title')}</h2>
                <p>{t('credits.form.hint')}</p>
              </div>
            </header>
            <AdjustCreditForm
              key={userId}
              userId={userId}
              memberName={memberName}
              balance={wallet.data.balance}
              limit={wallet.data.adjustmentLimit}
            />
          </section>
        )}
        <MemberCreditLedger key={`ledger-${userId}`} userId={userId} />
      </>
    );
  } else if (userId === '' || (wallet.error instanceof ApiError && wallet.error.status === 404)) {
    body = (
      <p className="cortex-admin-error" role="alert">
        {t('credits.member.notFound')}
      </p>
    );
  } else if (wallet.error instanceof ApiError && wallet.error.status === 503) {
    body = (
      <output className="cortex-admin-disabled-banner">{t('credits.member.turnedOff')}</output>
    );
  } else if (wallet.isError) {
    body = (
      <div className="cortex-admin-error">
        <p role="alert">{t('credits.member.loadError')}</p>
        <button type="button" className="cortex-admin-btn" onClick={() => void wallet.refetch()}>
          {t('credits.retry')}
        </button>
      </div>
    );
  } else {
    body = <output className="cortex-admin-loading">{t('credits.member.loading')}</output>;
  }

  return (
    <div className="member-credits">
      <div>
        <Link className="cortex-admin-back-link" to="/credits">
          <ArrowLeft size={16} aria-hidden="true" /> {t('credits.member.back')}
        </Link>
        <PageHeading
          eyebrow={t('credits.eyebrow')}
          title={user ? memberName : t('credits.member.title')}
          description={user?.email}
        />
      </div>
      {body}
    </div>
  );
}
