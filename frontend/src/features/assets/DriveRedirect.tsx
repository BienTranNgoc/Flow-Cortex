import { Navigate, useSearchParams } from 'react-router-dom';

/** `/drive` moved into the library; its Memory link leads to the result history. */
export function DriveRedirect() {
  const [params] = useSearchParams();
  const to = params.get('tab') === 'memory' ? '/assets?tab=history' : '/assets';
  return <Navigate to={to} replace />;
}
