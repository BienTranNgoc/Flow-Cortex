import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { StatusPill } from '../../app/StatusPill';
import { useModalDialog } from '../../app/useModalDialog';
import { blockStrayEnter } from './dialogGuard';
import { PREVIEW_SIZES, previewImage, type PreviewLook, type PreviewSize } from './previews';

interface PreviewDialogProps {
  readonly look: PreviewLook;
  readonly onClose: () => void;
}

/** A capture of the sign-in page in one look; nothing a visitor sees changes. */
export function PreviewDialog({ look, onClose }: Readonly<PreviewDialogProps>) {
  const { t } = useTranslation();
  const titleId = useId();
  const dialogRef = useModalDialog();
  const [size, setSize] = useState<PreviewSize>('desktop');
  const lookName = t(`authLook.looks.${look}.name`);

  return (
    <dialog
      ref={dialogRef}
      className="cortex-admin-account-dialog auth-look-dialog auth-look-preview"
      aria-labelledby={titleId}
      onClose={onClose}
      onKeyDown={blockStrayEnter}
    >
      <div className="auth-look-dialog__form">
        <div className="auth-look-preview__bar">
          <h2 id={titleId}>{lookName}</h2>
          <StatusPill tone="warning" label={t('authLook.preview.badge')} />
          <div role="group" aria-label={t('authLook.preview.sizeLabel')}>
            {(Object.keys(PREVIEW_SIZES) as PreviewSize[]).map((name) => (
              <button
                key={name}
                type="button"
                className="cortex-admin-btn"
                aria-pressed={size === name}
                onClick={() => setSize(name)}
              >
                {t(`authLook.preview.${name}`)}
              </button>
            ))}
          </div>
          <button
            type="button"
            className="cortex-admin-btn auth-look-preview__close"
            onClick={() => dialogRef.current?.close()}
          >
            {t('authLook.preview.close')}
          </button>
        </div>
        <div className="auth-look-dialog__body auth-look-preview__body">
          <img
            src={previewImage(look, size)}
            {...PREVIEW_SIZES[size]}
            alt={t('authLook.preview.alt', {
              look: lookName,
              size: t(`authLook.preview.${size}`),
            })}
          />
        </div>
      </div>
    </dialog>
  );
}
