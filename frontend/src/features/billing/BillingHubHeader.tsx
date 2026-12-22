import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { NavLink } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { useFeatures } from '../../app/useFeatures';

export function BillingHubHeader({
  actions,
  profiles = false,
}: Readonly<{
  actions?: ReactNode;
  profiles?: boolean;
}>) {
  const { t } = useTranslation();
  const { credits, checkout } = useFeatures();
  return (
    <header className="billing-hub-header">
      <PageHeading
        title={t('billing.hub.title')}
        lede={profiles ? t('billing.profiles.lede') : t('billing.hub.lede')}
        actions={actions}
      />
      <nav className="page-tabs page-tabs--pills" aria-label={t('billing.hub.navigation')}>
        <NavLink className="page-tabs__item" to="/pricing">
          {t('billing.pricing.title')}
        </NavLink>
        {checkout && (
          <NavLink className="page-tabs__item" to="/billing/topup">
            {t('billing.topup.title')}
          </NavLink>
        )}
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
