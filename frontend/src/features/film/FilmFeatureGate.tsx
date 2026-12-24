import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useFeaturesQuery } from '../../app/useFeatures';

/** A film address while the switch is off says so in one sentence and offers no retry. */
export function FilmFeatureGate({ children }: Readonly<{ children: ReactNode }>) {
  const { t } = useTranslation();
  const features = useFeaturesQuery();
  if (features.isPending)
    return (
      <BusyRegion label={t('film.loading')} className="gate-loading">
        <Skeleton shape="card" />
      </BusyRegion>
    );
  if (!features.data)
    return (
      <StatusBlock
        kind="error"
        message={t('film.page.readFailed')}
        action={{ label: t('film.page.retry'), onClick: () => void features.refetch() }}
      />
    );
  return features.data.filmStudio ? children : <p>{t('film.closed')}</p>;
}
