import { useId, type ReactNode, type RefObject } from 'react';
import { useModalDialog } from '../../../lib/useModalDialog';

interface EntityDialogShellProps {
  readonly open: boolean;
  readonly title: string;
  readonly initialFocus: RefObject<HTMLElement | null>;
  readonly busy?: boolean | undefined;
  readonly wide?: boolean | undefined;
  readonly onCancel: () => void;
  readonly children: ReactNode;
}

export function EntityDialogShell({
  open,
  title,
  initialFocus,
  busy = false,
  wide = false,
  onCancel,
  children,
}: Readonly<EntityDialogShellProps>) {
  const titleId = useId();
  const dialogRef = useModalDialog(open, initialFocus);

  return (
    <dialog
      ref={dialogRef}
      className={wide ? 'entities-dialog entities-dialog--wide' : 'entities-dialog'}
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        if (!busy) onCancel();
      }}
      onClose={() => {
        if (!open) return;
        if (busy) dialogRef.current?.showModal();
        else onCancel();
      }}
    >
      {open && (
        <>
          <h2 id={titleId} className="entities-dialog__title">
            {title}
          </h2>
          {children}
        </>
      )}
    </dialog>
  );
}
