import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import { activeLocale } from '../../../lib/i18n';
import { formatBytes } from '../assetFormat';
import { useAssetUsage } from '../hooks/useAssetQueries';

const KINDS = ['video', 'image', 'audio'] as const;

/** Storage used by the space: the total, and the share of each kind, in tabular figures. */
export function UsageMeter() {
  const { t } = useTranslation();
  const locale = activeLocale();
  const usage = useAssetUsage();

  if (usage.isPending) {
    return (
      <BusyRegion label={t('assets.usage.loading')} className="assets-usage">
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

  const { total, byKind } = usage.data;
  return (
    <section className="assets-usage" aria-label={t('assets.usage.label')}>
      <p className="assets-usage__total">
        <span className="assets-num">
          {t('assets.usage.used', { size: formatBytes(total.bytes, locale) })}
        </span>
        <span className="assets-usage__files assets-num">
          {t('assets.usage.files', { count: total.count })}
        </span>
      </p>
      <div className="assets-usage__bar" aria-hidden="true">
        {KINDS.map((kind) => (
          <span
            key={kind}
            className={`assets-usage__segment assets-usage__segment--${kind}`}
            style={{
              width: total.bytes > 0 ? `${(byKind[kind].bytes / total.bytes) * 100}%` : '0%',
            }}
          />
        ))}
      </div>
      <ul className="assets-usage__kinds">
        {KINDS.map((kind) => (
          <li key={kind} className="assets-num">
            <span className={`assets-usage__dot assets-usage__dot--${kind}`} aria-hidden="true" />
            {t('assets.usage.kindLine', {
              kind: t(`assets.kind.${kind}`),
              size: formatBytes(byKind[kind].bytes, locale),
            })}
          </li>
        ))}
      </ul>
    </section>
  );
}
