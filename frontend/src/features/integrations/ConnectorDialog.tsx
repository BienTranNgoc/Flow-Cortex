import { useId, useRef, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../lib/useModalDialog';

interface ConnectorDialogProps {
  readonly open: boolean;
  readonly title: string;
  readonly onClose: () => void;
  readonly children: ReactNode;
}

/** A native modal for one integration: titled, closed by its button or Escape, focus on the close button first. */
export function ConnectorDialog({ open, title, onClose, children }: Readonly<ConnectorDialogProps>) {
  const { t } = useTranslation();
  const titleId = useId();
  const closeRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, closeRef);

  return (
    <dialog
      ref={dialogRef}
      className="integrations-dialog"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
      onClose={() => {
        if (open) onClose();
      }}
    >
      <div className="integrations-dialog__head">
        <h2 id={titleId}>{title}</h2>
        <button ref={closeRef} type="button" onClick={onClose}>
          {t('integrations.dialog.close')}
        </button>
      </div>
      {open && <div className="integrations-dialog__body">{children}</div>}
    </dialog>
  );
}
