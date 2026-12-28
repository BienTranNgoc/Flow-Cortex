import { useId, useRef, type ReactNode, type RefObject } from 'react';
// The dialog is dressed like the one that stops a run.
import '../features/workflow/WorkflowPages.css';
import { useModalDialog } from '../lib/useModalDialog';

interface ConfirmDialogProps {
  open: boolean;
  title: string;
  children: ReactNode;
  cancelLabel: string;
  confirmLabel: string;
  busyLabel: string;
  /** The action is being sent: both choices hold until it answers. */
  busy: boolean;
  /** The action takes something away, so its button is drawn as a warning. */
  danger?: boolean;
  /** Where focus starts instead of on the harmless choice, such as a field to fill in. */
  initialFocus?: RefObject<HTMLElement>;
  onCancel: () => void;
  onConfirm: () => void;
}

/**
 * A native modal dialog that asks before an action: focus starts on the harmless choice, Escape
 * means that choice, and focus goes back to whatever opened it.
 */
export function ConfirmDialog({
  open,
  title,
  children,
  cancelLabel,
  confirmLabel,
  busyLabel,
  busy,
  danger = false,
  initialFocus,
  onCancel,
  onConfirm,
}: Readonly<ConfirmDialogProps>) {
  const titleId = useId();
  const textId = useId();
  const cancelRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, initialFocus ?? cancelRef);

  return (
    <dialog
      ref={dialogRef}
      className="stop-run-dialog"
      aria-labelledby={titleId}
      aria-describedby={textId}
      onCancel={(event) => {
        event.preventDefault();
        if (!busy) onCancel();
      }}
      // A browser may close the dialog on a repeated Escape despite `preventDefault`.
      onClose={() => {
        if (open) onCancel();
      }}
    >
      <h2 id={titleId}>{title}</h2>
      <div id={textId}>{children}</div>
      <div className="stop-run-actions">
        <button
          ref={cancelRef}
          type="button"
          onClick={() => {
            if (!busy) onCancel();
          }}
          aria-disabled={busy}
        >
          {cancelLabel}
        </button>
        <button
          type="button"
          className={danger ? 'stop-run-confirm' : 'cortex-btn cortex-btn--primary'}
          onClick={() => {
            if (!busy) onConfirm();
          }}
          aria-disabled={busy}
          aria-busy={busy}
        >
          {busy ? busyLabel : confirmLabel}
        </button>
      </div>
    </dialog>
  );
}
