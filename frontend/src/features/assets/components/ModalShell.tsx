import { useId, type ReactNode, type RefObject } from 'react';
import { useModalDialog } from '../../../lib/useModalDialog';

interface ModalShellProps {
  /** The dialog is open while this is true; its content is mounted only then, so a form starts fresh each time. */
  readonly open: boolean;
  readonly title: string;
  /** Takes focus when the dialog opens. */
  readonly initialFocus: RefObject<HTMLElement | null>;
  /** The saving action is running: Escape and Cancel hold until it answers. */
  readonly busy: boolean;
  readonly onCancel: () => void;
  readonly children: ReactNode;
}

/** A native modal `<dialog>` labelled by its title: Escape means cancel, and focus goes back to the control that opened it. */
export function ModalShell({
  open,
  title,
  initialFocus,
  busy,
  onCancel,
  children,
}: Readonly<ModalShellProps>) {
  const titleId = useId();
  const dialogRef = useModalDialog(open, initialFocus);

  return (
    <dialog
      ref={dialogRef}
      className="assets-dialog"
      aria-labelledby={titleId}
      // React passes on the cancel and close of a confirmation opened inside this dialog; only its own count.
      onCancel={(event) => {
        if (event.target !== event.currentTarget) return;
        event.preventDefault();
        if (!busy) onCancel();
      }}
      // A browser may close the dialog on a repeated Escape despite `preventDefault`.
      onClose={(event) => {
        if (!open || event.target !== event.currentTarget) return;
        if (busy) dialogRef.current?.showModal();
        else onCancel();
      }}
    >
      {open && (
        <>
          <h2 id={titleId} className="assets-dialog__title">
            {title}
          </h2>
          {children}
        </>
      )}
    </dialog>
  );
}
