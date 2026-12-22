import type { ReactNode } from 'react';
import { Navigate } from 'react-router-dom';
import { useFeaturesQuery } from '../../app/useFeatures';

/**
 * The schedules route exists only while the `schedules` switch is on. While the switch is still
 * being read nothing renders (so the page never flashes and sends no request); off, or unreadable,
 * sends the visitor to the run history.
 */
export function SchedulesFeatureGate({ children }: Readonly<{ children: ReactNode }>) {
  const features = useFeaturesQuery();
  if (features.isPending) return null;
  return features.data?.schedules ? children : <Navigate to="/runs" replace />;
}
