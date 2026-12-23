import { Navigate, useLocation } from 'react-router-dom';
import { useFeatures } from '../../app/useFeatures';
import { CheckoutPage } from './CheckoutPage';
import { TopupPage } from './TopupPage';
import { TOPUPS_PATH, TOPUP_ENTRY_PATH } from './topups';
import { useTopupsAvailable } from './useTopups';

/**
 * The one address every top-up link leads to: the VietQR page while it is on, else checkout while that is
 * on, else the VietQR page, which says payment is not open yet. The list address of VietQR orders leads here.
 */
export function TopupEntryPage() {
  const { pathname, search } = useLocation();
  const vietQr = useTopupsAvailable();
  const { checkout } = useFeatures();
  if (pathname === TOPUPS_PATH) {
    return <Navigate to={`${TOPUP_ENTRY_PATH}${search}`} replace />;
  }
  return !vietQr && checkout ? <CheckoutPage /> : <TopupPage />;
}
