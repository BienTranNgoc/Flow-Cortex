import { Images, UploadSimple } from '@phosphor-icons/react';
import type { RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import './library.css';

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

/** Nothing matches the filters: say so, with Clear filters. */
export function LibraryNoMatch({ onClear }: Readonly<{ onClear: () => void }>) {
  const { t } = useTranslation();
  return (
    <StatusBlock
      kind="empty"
      message={t('assets.list.noMatch')}
      action={{ label: t('assets.list.noMatchAction'), onClick: onClear }}
    />
  );
}

interface LibraryEmptyProps {
  readonly onUpload: () => void;
  readonly buttonRef: RefObject<HTMLButtonElement>;
}

/** No files yet: what to put here, and the way to do it. */
export function LibraryEmpty({ onUpload, buttonRef }: Readonly<LibraryEmptyProps>) {
  const { t } = useTranslation();
  return (
    <div className="library-empty">
      <Images aria-hidden="true" className="library-empty__icon" weight="duotone" />
      <h2>{t('assets.list.emptyTitle')}</h2>
      <p>{t('assets.list.emptyBody')}</p>
      <button
        ref={buttonRef}
        type="button"
        className="assets-button assets-button--primary"
        onClick={onUpload}
      >
        <UploadSimple aria-hidden="true" />
        {t('assets.list.emptyAction')}
      </button>
    </div>
  );
}
