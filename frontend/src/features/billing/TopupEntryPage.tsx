import { Navigate, useLocation } from 'react-router-dom';
import { TopupPage } from './TopupPage';
import { TOPUPS_PATH, TOPUP_ENTRY_PATH } from './topups';

/** The one address every top-up link leads to. The list address of VietQR orders leads here. */
export function TopupEntryPage() {
  const { pathname, search } = useLocation();
  if (pathname === TOPUPS_PATH) {
    return <Navigate to={`${TOPUP_ENTRY_PATH}${search}`} replace />;
  }
  return <TopupPage />;
}
