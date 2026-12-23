import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { NavLink } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { useFeatures } from '../../app/useFeatures';
import { TOPUP_ENTRY_PATH } from './topups';
import { useTopupEntryOpen } from './useTopups';

export function BillingHubHeader({
  actions,
  profiles = false,
}: Readonly<{
  actions?: ReactNode;
  profiles?: boolean;
}>) {
  const { t } = useTranslation();
  const { credits } = useFeatures();
  const topupOpen = useTopupEntryOpen();
  return (
    <header className="billing-hub-header">
      <PageHeading
        title={t('billing.hub.title')}
        lede={profiles ? t('billing.profiles.lede') : t('billing.hub.lede')}
        actions={actions}
      />
      <nav className="page-tabs page-tabs--pills" aria-label={t('billing.hub.navigation')}>
        {topupOpen && (
          <NavLink className="page-tabs__item" to={TOPUP_ENTRY_PATH}>
            {t('billing.topup.tab')}
          </NavLink>
        )}
        <NavLink className="page-tabs__item" to="/pricing">
          {t('billing.pricing.title')}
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
