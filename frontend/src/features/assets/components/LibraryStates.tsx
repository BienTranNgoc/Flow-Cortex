import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';

/** Placeholder tiles in a busy region while the first page loads. */
export function GridLoading() {
  const { t } = useTranslation();
  return (
    <BusyRegion label={t('assets.page.loading')} className="assets-grid assets-grid--loading">
      <Skeleton shape="card" count={8} />
    </BusyRegion>
  );
}

/** The grid's read failed: the one line and a Retry that sends the same request again. */
export function GridFailed({ onRetry }: Readonly<{ onRetry: () => void }>) {
  const { t } = useTranslation();
  return (
    <StatusBlock
      kind="error"
      message={t('assets.page.failed')}
      action={{ label: t('assets.page.retry'), onClick: onRetry }}
    />
  );
}

interface LibraryEmptyProps {
  /** Filters are active, so an empty answer means "no match", not "no assets yet". */
  readonly filtered: boolean;
  readonly onClear: () => void;
}

/** Nothing to show: "no assets yet" with a way to make some, or "no match" with Clear filters. */
export function LibraryEmpty({ filtered, onClear }: Readonly<LibraryEmptyProps>) {
  const { t } = useTranslation();
  return filtered ? (
    <StatusBlock
      kind="empty"
      message={t('assets.list.noMatch')}
      action={{ label: t('assets.list.noMatchAction'), onClick: onClear }}
    />
  ) : (
    <StatusBlock
      kind="empty"
      message={t('assets.list.emptyTitle')}
      action={{ label: t('assets.list.emptyAction'), to: '/workflows' }}
    />
  );
}
