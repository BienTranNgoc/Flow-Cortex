import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { NavLink } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { PLANS_PATH } from './plans';
import { TOPUPS_PATH } from './topups';
import { useTopupsAvailable } from './useTopups';

export function BillingHubHeader({
  actions,
  profiles = false,
}: Readonly<{
  actions?: ReactNode;
  profiles?: boolean;
}>) {
  const { t } = useTranslation();
  const topups = useTopupsAvailable();
  return (
    <header className="billing-hub-header">
      <PageHeading
        title={t('billing.hub.title')}
        lede={profiles ? t('billing.profiles.lede') : t('billing.hub.lede')}
        actions={actions}
      />
      <nav className="page-tabs page-tabs--pills" aria-label={t('billing.hub.navigation')}>
        {topups && (
          <>
            <NavLink className="page-tabs__item" to={PLANS_PATH}>
              {t('billing.plans.tab')}
            </NavLink>
            <NavLink className="page-tabs__item" to={TOPUPS_PATH}>
              {t('billing.topup.tab')}
            </NavLink>
          </>
        )}
        <NavLink className="page-tabs__item" to="/billing/transactions">
          {t('billing.history.title')}
        </NavLink>
        <NavLink className="page-tabs__item" to="/billing/profiles">
          {t('billing.profiles.title')}
        </NavLink>
      </nav>
    </header>
  );
}
