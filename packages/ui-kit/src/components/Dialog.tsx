import { useEffect, useId, useRef, type ReactNode, type RefObject } from 'react';
import { cn } from '../lib/cn';
import './Dialog.css';

export interface DialogProps {
  readonly open: boolean;
  /** Asked for by Escape and by a press on the backdrop, never while `busy`. */
  readonly onClose: () => void;
  readonly title: string;
  readonly description?: ReactNode;
  readonly children?: ReactNode;
  /** The actions; they stay in view while the body scrolls. */
  readonly footer?: ReactNode;
  readonly size?: 'sm' | 'md' | undefined;
  /** Keeps the dialog open until the work in it is done. */
  readonly busy?: boolean | undefined;
  /** The safe element to focus on opening; the title when left out. */
  readonly initialFocus?: RefObject<HTMLElement> | undefined;
  readonly className?: string | undefined;
}

function showModal(dialog: HTMLDialogElement): void {
  if (dialog.open) return;
  if (typeof dialog.showModal === 'function') dialog.showModal();
  else dialog.setAttribute('open', '');
}

function hideModal(dialog: HTMLDialogElement): void {
  if (!dialog.open) return;
  if (typeof dialog.close === 'function') dialog.close();
  else dialog.removeAttribute('open');
}

/**
 * Native modal `<dialog>`: the browser keeps focus inside and the rest of the page inert. Its
 * content is mounted only while it is open.
 */
export function Dialog({
  open,
  onClose,
  title,
  description,
  children,
  footer,
  size = 'md',
  busy = false,
  initialFocus,
  className,
}: Readonly<DialogProps>) {
  const titleId = useId();
  const descriptionId = useId();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleRef = useRef<HTMLHeadingElement>(null);
  const pressBeganInside = useRef(false);
  const initialFocusRef = useRef(initialFocus);
  initialFocusRef.current = initialFocus;

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!open || !dialog) return undefined;
    const opener = document.activeElement;
    showModal(dialog);
    (initialFocusRef.current?.current ?? titleRef.current)?.focus();
    return () => {
      hideModal(dialog);
      if (opener instanceof HTMLElement && opener.isConnected) opener.focus();
    };
  }, [open]);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!open || !dialog) return undefined;

    // `cancel` from a file field inside the dialog bubbles up to here.
    const handleCancel = (event: Event) => {
      if (event.target !== dialog) return;
      event.preventDefault();
      if (!busy) onClose();
    };
    // A browser may close the dialog on a repeated Escape despite `preventDefault`.
    const handleClose = (event: Event) => {
      if (event.target !== dialog || dialog.open) return;
      if (busy) showModal(dialog);
      else onClose();
    };
    const handleMouseDown = (event: Event) => {
      pressBeganInside.current = event.target !== dialog;
    };
    // Selecting text and letting go over the backdrop is not a press on the backdrop.
    const handleClick = (event: Event) => {
      if (event.target === dialog && !pressBeganInside.current && !busy) onClose();
    };

    dialog.addEventListener('cancel', handleCancel);
    dialog.addEventListener('close', handleClose);
    dialog.addEventListener('mousedown', handleMouseDown);
    dialog.addEventListener('click', handleClick);
    return () => {
      dialog.removeEventListener('cancel', handleCancel);
      dialog.removeEventListener('close', handleClose);
      dialog.removeEventListener('mousedown', handleMouseDown);
      dialog.removeEventListener('click', handleClick);
    };
  }, [open, busy, onClose]);

  return (
    <dialog
      ref={dialogRef}
      className={cn('fc-dialog', `fc-dialog--${size}`, className)}
      aria-labelledby={titleId}
      aria-describedby={description ? descriptionId : undefined}
    >
      {open && (
        <div className="fc-dialog__frame">
          <h2 ref={titleRef} id={titleId} className="fc-dialog__title" tabIndex={-1}>
            {title}
          </h2>
          <div className="fc-dialog__body">
            {description && (
              <p id={descriptionId} className="fc-dialog__description">
                {description}
              </p>
            )}
            {children}
          </div>
          {footer && <div className="fc-dialog__footer">{footer}</div>}
        </div>
      )}
    </dialog>
  );
}
