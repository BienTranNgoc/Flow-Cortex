import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { TOPUP_ENTRY_PATH } from '../billing/topups';
import { useTopupsAvailable } from '../billing/useTopups';
import { formatCompactCredits } from './formatCredits';
import { creditsUsed, walletTier } from './walletTier';
import type { Wallet } from './useBalance';
import './WalletBadge.css';

export function WalletBadge({ wallet }: Readonly<{ wallet: Wallet }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const tier = walletTier(wallet.balance, wallet.granted);
  const amount = formatNumber(wallet.balance, locale);
  const compactAmount = formatCompactCredits(wallet.balance, locale);
  const topupOpen = useTopupsAvailable();
  return (
    <Link
      to={topupOpen ? TOPUP_ENTRY_PATH : '/profile'}
      className="wallet-badge"
      data-tier={tier}
      aria-label={t(topupOpen ? 'credits.wallet.ariaTopup' : 'credits.wallet.aria', {
        amount,
        tier: t(`credits.wallet.tier.${tier}`),
      })}
      title={t('credits.wallet.used', {
        used: formatNumber(creditsUsed(wallet.balance, wallet.granted), locale),
        granted: formatNumber(wallet.granted, locale),
      })}
    >
      <span className="wallet-badge__dot" aria-hidden="true" />
      <span className="wallet-badge__full">{t('common.nav.credits', { amount: compactAmount })}</span>
      <span className="wallet-badge__short" aria-hidden="true">
        {compactAmount}
      </span>
    </Link>
  );
}
