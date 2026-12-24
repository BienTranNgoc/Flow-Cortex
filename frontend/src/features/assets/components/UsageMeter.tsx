import { Trash } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import { useFeatures } from '../../../app/useFeatures';
import { activeLocale } from '../../../lib/i18n';
import { formatBytes } from '../assetFormat';
import { useAssetUsage } from '../hooks/useAssetQueries';
import './library.css';

/** How much of the upload storage is used, what counts towards it, and what a full one means. */
export function UsageMeter() {
  const { t } = useTranslation();
  const locale = activeLocale();
  const usage = useAssetUsage();
  const { trash } = useFeatures();

  if (usage.isPending) {
    return (
      <BusyRegion label={t('assets.usage.loading')}>
        <Skeleton shape="row" />
      </BusyRegion>
    );
  }
  if (usage.isError) {
    return (
      <StatusBlock
        kind="error"
        message={t('assets.usage.failed')}
        action={{ label: t('assets.usage.retry'), onClick: () => void usage.refetch() }}
      />
    );
  }

  const { usedBytes, maxBytes } = usage.data.uploads;
  const full = usedBytes >= maxBytes;
  const percent = full ? 100 : Math.floor((usedBytes / maxBytes) * 100);
  const used = t('assets.usage.used', {
    size: formatBytes(usedBytes, locale),
    max: formatBytes(maxBytes, locale),
  });
  return (
    <>
      <section
        className={full ? 'storage-bar storage-bar--full' : 'storage-bar'}
        aria-label={t('assets.usage.label')}
      >
        <span className="assets-num">{used}</span>
        <div
          className="upload-bar storage-bar__track"
          role="meter"
          aria-label={t('assets.usage.meterLabel')}
          aria-valuemin={0}
          aria-valuemax={100}
          aria-valuenow={percent}
          aria-valuetext={used}
        >
          <span style={{ width: `${percent}%` }} />
        </div>
        {trash && (
          <Link to="/trash" className="action-link">
            <Trash aria-hidden="true" />
            {t('assets.usage.trash')}
          </Link>
        )}
        <span className="storage-bar__note">{t('assets.usage.note')}</span>
      </section>
      {full && (
        <p role="alert" className="storage-full">
          {t('assets.usage.full')}
        </p>
      )}
    </>
  );
}
