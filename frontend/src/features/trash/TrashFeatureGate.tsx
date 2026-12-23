import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Navigate } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { useFeaturesQuery } from '../../app/useFeatures';

/** The Trash route exists only while the Trash switch is on; off (or unreadable) sends the visitor home. */
export function TrashFeatureGate({ children }: Readonly<{ children: ReactNode }>) {
  const { t } = useTranslation();
  const features = useFeaturesQuery();
  if (features.isPending)
    return (
      <BusyRegion label={t('trash.loading')} className="gate-loading">
        <Skeleton shape="row" count={4} />
      </BusyRegion>
    );
  return features.data?.trash ? children : <Navigate to="/" replace />;
}
