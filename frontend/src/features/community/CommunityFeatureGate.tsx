import type { ReactNode } from 'react';
import { Navigate } from 'react-router-dom';
import { useFeaturesQuery } from '../../app/useFeatures';

/**
 * Member pages exist only while the `community` switch is on. While the switch is still being read
 * nothing renders; off, or unreadable, sends the visitor home.
 */
export function CommunityFeatureGate({ children }: Readonly<{ children: ReactNode }>) {
  const features = useFeaturesQuery();
  if (features.isPending) return null;
  return features.data?.community ? children : <Navigate to="/" replace />;
}
