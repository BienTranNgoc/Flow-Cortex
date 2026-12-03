import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Navigate } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { useFeaturesQuery } from '../../app/useFeatures';

/** Chat routes exist only while the chat switch is on; off (or unreadable) sends the visitor home. */
export function ChatFeatureGate({ children }: Readonly<{ children: ReactNode }>) {
  const { t } = useTranslation();
  const features = useFeaturesQuery();
  if (features.isPending)
    return (
      <BusyRegion label={t('common.home.loading')} className="gate-loading">
        <Skeleton shape="card" />
      </BusyRegion>
    );
  return features.data?.chat ? children : <Navigate to="/" replace />;
}
