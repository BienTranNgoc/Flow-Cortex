import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { NavLink } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { useFeatures } from '../../app/useFeatures';
import { PLANS_PATH } from './plans';
import { TOPUP_ENTRY_PATH } from './topups';

export function BillingHubHeader({
  actions,
  profiles = false,
}: Readonly<{
  actions?: ReactNode;
  profiles?: boolean;
}>) {
  const { t } = useTranslation();
  const { credits } = useFeatures();
  return (
    <header className="billing-hub-header">
      <PageHeading
        title={t('billing.hub.title')}
        lede={profiles ? t('billing.profiles.lede') : t('billing.hub.lede')}
        actions={actions}
      />
      <nav className="page-tabs page-tabs--pills" aria-label={t('billing.hub.navigation')}>
        {/* Both show their prices while payment is not open too. */}
        <NavLink className="page-tabs__item" to={PLANS_PATH}>
          {t('billing.plans.tab')}
        </NavLink>
        <NavLink className="page-tabs__item" to={TOPUP_ENTRY_PATH}>
          {t('billing.topup.tab')}
        </NavLink>
        <NavLink className="page-tabs__item" to="/billing/transactions">
          {t('billing.history.title')}
        </NavLink>
        <NavLink className="page-tabs__item" to="/billing/profiles">
          {t('billing.profiles.title')}
        </NavLink>
        {credits && (
          <NavLink className="page-tabs__item" to="/billing/credits">
            {t('credits.ledger.title')}
          </NavLink>
        )}
      </nav>
    </header>
  );
}
