import { useEffect, useId, useRef, type ReactNode } from 'react';

export interface ConfirmDialogProps {
  readonly open: boolean;
  readonly title: string;
  readonly description: string;
  readonly confirmLabel: string;
  readonly cancelLabel: string;
  readonly tone?: 'default' | 'danger';
  readonly busy?: boolean;
  readonly icon?: ReactNode;
  readonly onConfirm: () => void;
  readonly onCancel: () => void;
  readonly className?: string;
}

/** Native `<dialog>` confirmation modal with backdrop click and Escape support. */
export function ConfirmDialog({
  open,
  title,
  description,
  confirmLabel,
  cancelLabel,
  tone = 'default',
  busy = false,
  icon,
  onConfirm,
  onCancel,
  className,
}: Readonly<ConfirmDialogProps>) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const descId = useId();

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (open && !dialog.open) {
      if (typeof dialog.showModal === 'function') {
        dialog.showModal();
      } else {
        dialog.setAttribute('open', '');
      }
    } else if (!open && dialog.open) {
      if (typeof dialog.close === 'function') {
        dialog.close();
      } else {
        dialog.removeAttribute('open');
      }
    }
  }, [open]);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    const handleBackdropClick = (event: MouseEvent) => {
      if (event.target === dialog && !busy) {
        onCancel();
      }
    };
    const handleCancel = (event: Event) => {
      event.preventDefault();
      if (!busy) {
        onCancel();
      }
    };
    dialog.addEventListener('click', handleBackdropClick);
    dialog.addEventListener('cancel', handleCancel);
    return () => {
      dialog.removeEventListener('click', handleBackdropClick);
      dialog.removeEventListener('cancel', handleCancel);
    };
  }, [busy, onCancel]);

  return (
    <dialog
      ref={dialogRef}
      className={className ? `cortex-confirm-dialog ${className}` : 'cortex-confirm-dialog'}
      aria-labelledby={titleId}
      aria-describedby={descId}
    >
      <div className="cortex-confirm-dialog__body">
        {icon && (
          <div
            className={`cortex-confirm-dialog__icon cortex-confirm-dialog__icon--${tone}`}
            aria-hidden="true"
          >
            {icon}
          </div>
        )}
        <h2 id={titleId} className="cortex-confirm-dialog__title">
          {title}
        </h2>
        <p id={descId} className="cortex-confirm-dialog__desc">
          {description}
        </p>
      </div>
      <div className="cortex-confirm-dialog__actions">
        <button
          type="button"
          className="cortex-confirm-dialog__cancel"
          disabled={busy}
          onClick={onCancel}
        >
          {cancelLabel}
        </button>
        <button
          type="button"
          className={`cortex-confirm-dialog__confirm cortex-confirm-dialog__confirm--${tone}`}
          disabled={busy}
          onClick={onConfirm}
        >
          {confirmLabel}
        </button>
      </div>
    </dialog>
  );
}
