import { useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { EntityDialogShell } from './EntityDialogShell';

interface TrashEntityDialogProps {
  readonly open: boolean;
  readonly entityName: string;
  readonly linkedRunsCount?: number | undefined;
  readonly busy: boolean;
  readonly error?: string | null | undefined;
  readonly onCancel: () => void;
  readonly onConfirm: () => void;
}

export function TrashEntityDialog({
  open,
  entityName,
  linkedRunsCount = 0,
  busy,
  error,
  onCancel,
  onConfirm,
}: Readonly<TrashEntityDialogProps>) {
  const { t } = useTranslation();
  const cancelRef = useRef<HTMLButtonElement>(null);

  return (
    <EntityDialogShell
      open={open}
      title={t('entities.dialog.delete.title')}
      initialFocus={cancelRef}
      busy={busy}
      onCancel={onCancel}
    >
      <p className="entities-dialog__text">
        {t('entities.dialog.delete.message', { name: entityName })}
      </p>
      {linkedRunsCount > 0 && (
        <div className="entities-alert entities-alert--warning">
          <p className="entities-alert__text">
            {t('entities.dialog.delete.usedInRunsWarning', { count: linkedRunsCount })}
          </p>
        </div>
      )}
      {error && (
        <p role="alert" className="entities-field__error">
          {error}
        </p>
      )}
      <div className="entities-dialog__actions">
        <button
          ref={cancelRef}
          type="button"
          className="entities-button"
          disabled={busy}
          onClick={onCancel}
        >
          {t('entities.dialog.cancel')}
        </button>
        <button
          type="button"
          className="entities-button entities-button--danger"
          disabled={busy}
          aria-busy={busy || undefined}
          onClick={onConfirm}
        >
          {busy ? t('entities.dialog.delete.busy') : t('entities.dialog.delete.confirm')}
        </button>
      </div>
    </EntityDialogShell>
  );
}

interface UnsavedLeaveDialogProps {
  readonly open: boolean;
  readonly onStay: () => void;
  readonly onDiscard: () => void;
}

export function UnsavedLeaveDialog({
  open,
  onStay,
  onDiscard,
}: Readonly<UnsavedLeaveDialogProps>) {
  const { t } = useTranslation();
  const stayRef = useRef<HTMLButtonElement>(null);

  return (
    <EntityDialogShell
      open={open}
      title={t('entities.dialog.unsaved.title')}
      initialFocus={stayRef}
      onCancel={onStay}
    >
      <p className="entities-dialog__text">{t('entities.dialog.unsaved.message')}</p>
      <div className="entities-dialog__actions">
        <button ref={stayRef} type="button" className="entities-button" onClick={onStay}>
          {t('entities.dialog.unsaved.stay')}
        </button>
        <button
          type="button"
          className="entities-button entities-button--danger"
          onClick={onDiscard}
        >
          {t('entities.dialog.unsaved.discard')}
        </button>
      </div>
    </EntityDialogShell>
  );
}

interface KindSwitchDialogProps {
  readonly open: boolean;
  readonly onCancel: () => void;
  readonly onConfirm: () => void;
}

export function KindSwitchDialog({
  open,
  onCancel,
  onConfirm,
}: Readonly<KindSwitchDialogProps>) {
  const { t } = useTranslation();
  const stayRef = useRef<HTMLButtonElement>(null);

  return (
    <EntityDialogShell
      open={open}
      title={t('entities.dialog.kindSwitch.title')}
      initialFocus={stayRef}
      onCancel={onCancel}
    >
      <p className="entities-dialog__text">{t('entities.dialog.kindSwitch.message')}</p>
      <div className="entities-dialog__actions">
        <button ref={stayRef} type="button" className="entities-button" onClick={onCancel}>
          {t('entities.dialog.kindSwitch.stay')}
        </button>
        <button
          type="button"
          className="entities-button entities-button--danger"
          onClick={onConfirm}
        >
          {t('entities.dialog.kindSwitch.confirm')}
        </button>
      </div>
    </EntityDialogShell>
  );
}
